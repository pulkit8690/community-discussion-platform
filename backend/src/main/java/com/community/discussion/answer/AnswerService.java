package com.community.discussion.answer;

import com.community.discussion.post.PostVisibility;
import com.community.discussion.search.SearchResult;
import com.community.discussion.search.SearchService;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * AI Answer: a short summary of the best public posts for a search, with citations.
 *
 * <p>Privacy rule, enforced here and nowhere else in the pipeline: retrieval is ALWAYS the anonymous reader's view
 * ({@link SearchService#publicSemanticHits}, then the full text is loaded through the same
 * {@link PostVisibility#where()} predicate with no viewer). So a post in a private community, or one that is deleted or
 * removed, can never reach the prompt or the sources, whoever is logged in, and the result is the same for every user.
 *
 * <p>Flow: flag off -> DISABLED; no model client or no semantic path -> UNAVAILABLE; nothing relevant -> NO_ANSWER
 * without calling the model; model failure -> UNAVAILABLE; otherwise the reply is cleaned and its citations validated
 * ({@link AnswerPostProcessor}).
 */
@Service
public class AnswerService {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);

    private final AnswerProperties properties;
    private final SearchService search;
    private final JdbcClient jdbc;
    private final ObjectProvider<AnswerLlm> llm;
    private final MeterRegistry meters;

    public AnswerService(AnswerProperties properties, SearchService search, JdbcClient jdbc, ObjectProvider<AnswerLlm> llm,
                         MeterRegistry meters) {
        this.properties = properties;
        this.search = search;
        this.jdbc = jdbc;
        this.llm = llm;
        this.meters = meters;
    }

    public AnswerResponse answer(String query) {
        long started = System.nanoTime();
        AnswerResponse response = compute(query);
        meters.counter("answer_served", "status", response.status().name()).increment();
        log.info("answer: {} with {} source(s) in {} ms", response.status(), response.sources().size(),
                (System.nanoTime() - started) / 1_000_000); // the query text is never logged
        return response;
    }

    private AnswerResponse compute(String query) {
        if (!properties.enabled()) {
            return AnswerResponse.disabled();
        }
        AnswerLlm model = llm.getIfAvailable();
        if (model == null) {
            log.warn("answer: enabled but no model client is configured (set GROQ_API_KEY and GROQ_MODEL)");
            return AnswerResponse.unavailable();
        }
        List<AnswerCandidate> posts;
        try {
            Optional<List<AnswerCandidate>> retrieved = retrieve(query);
            if (retrieved.isEmpty()) {
                return AnswerResponse.unavailable(); // no semantic path at all (indexing is off)
            }
            posts = retrieved.get();
        } catch (RuntimeException e) {
            log.warn("answer: retrieval failed ({})", e.toString());
            return AnswerResponse.unavailable();
        }
        if (posts.isEmpty()) {
            return AnswerResponse.noAnswer(model.modelName()); // nothing relevant: the model is not called
        }
        AnswerPrompt.Built prompt = AnswerPrompt.build(query, posts, properties.maxBodyChars());
        String raw;
        try {
            raw = model.complete(prompt.system(), prompt.user());
        } catch (RuntimeException e) {
            log.warn("answer: the model call failed ({})", e.toString());
            return AnswerResponse.unavailable();
        }
        return AnswerPostProcessor.process(raw, posts)
                .map(p -> AnswerResponse.answered(p.answer(), p.sources(), model.modelName()))
                .orElseGet(() -> AnswerResponse.noAnswer(model.modelName()));
    }

    /** Empty means "no semantic path"; an empty list means "nothing relevant". */
    private Optional<List<AnswerCandidate>> retrieve(String query) {
        Optional<List<SearchResult>> hits = search.publicSemanticHits(query);
        if (hits.isEmpty()) {
            return Optional.empty();
        }
        List<Long> ids = hits.get().stream().map(SearchResult::id).limit(properties.maxPosts()).toList();
        if (ids.isEmpty()) {
            return Optional.of(List.of());
        }
        Map<Long, Row> rows = jdbc.sql("""
                        SELECT p.id, p.title, p.body, c.slug AS community_slug, u.username AS author_name, p.created_at
                        FROM posts p JOIN communities c ON c.id = p.community_id JOIN users u ON u.id = p.author_id
                        WHERE p.id IN (:ids) AND\s""" + PostVisibility.where())
                .param("ids", ids).param("viewer", PostVisibility.viewerParam(null))
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("title"), rs.getString("body"),
                        rs.getString("community_slug"), rs.getString("author_name"),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .list().stream().collect(Collectors.toMap(Row::id, Function.identity()));
        List<AnswerCandidate> posts = new ArrayList<>();
        for (long id : ids) { // similarity order
            Row row = rows.get(id);
            if (row != null) {
                posts.add(new AnswerCandidate(posts.size() + 1, row.id, row.title, row.communitySlug, row.authorName,
                        row.createdAt, row.body == null ? "" : row.body));
            }
        }
        return Optional.of(posts);
    }

    private record Row(long id, String title, String body, String communitySlug, String authorName, java.time.Instant createdAt) {
    }
}
