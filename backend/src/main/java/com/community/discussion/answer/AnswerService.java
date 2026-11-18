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

import java.time.Instant;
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
 * That is also what makes the shared cache safe, and every cache hit re-checks that all the posts it was built from are
 * still publicly visible (otherwise the entry is dropped and the answer is rebuilt).
 *
 * <p>Flow: flag off -> DISABLED; no model client -> UNAVAILABLE; cache hit; no semantic path -> UNAVAILABLE; nothing
 * relevant -> NO_ANSWER without calling the model; model failure -> UNAVAILABLE; otherwise the reply is cleaned and its
 * citations validated ({@link AnswerPostProcessor}). ANSWERED and NO_ANSWER are cached, UNAVAILABLE never.
 */
@Service
public class AnswerService {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);

    /** A result plus the ids of every post that went into the prompt. */
    private record Outcome(AnswerResponse response, List<Long> sentPostIds) {
        static Outcome of(AnswerResponse response) {
            return new Outcome(response, List.of());
        }
    }

    private final AnswerProperties properties;
    private final SearchService search;
    private final JdbcClient jdbc;
    private final ObjectProvider<AnswerLlm> llm;
    private final AnswerCache cache;
    private final MeterRegistry meters;

    public AnswerService(AnswerProperties properties, SearchService search, JdbcClient jdbc, ObjectProvider<AnswerLlm> llm,
                         AnswerCache cache, MeterRegistry meters) {
        this.properties = properties;
        this.search = search;
        this.jdbc = jdbc;
        this.llm = llm;
        this.cache = cache;
        this.meters = meters;
    }

    public boolean enabled() {
        return properties.enabled();
    }

    public AnswerResponse answer(String query) {
        long started = System.nanoTime();
        AnswerResponse response = serve(query);
        meters.counter("answer_served", "status", response.status().name(), "cached", String.valueOf(response.cached())).increment();
        log.info("answer: {}{} with {} source(s) in {} ms", response.status(), response.cached() ? " (cached)" : "",
                response.sources().size(), (System.nanoTime() - started) / 1_000_000); // the query text is never logged
        return response;
    }

    private AnswerResponse serve(String query) {
        if (!properties.enabled()) {
            return AnswerResponse.disabled();
        }
        AnswerLlm model = llm.getIfAvailable();
        if (model == null) {
            log.warn("answer: enabled but no model client is configured (set GROQ_API_KEY and GROQ_MODEL)");
            return AnswerResponse.unavailable();
        }
        String modelName = model.modelName();
        Optional<AnswerCache.Entry> hit = cache.get(query, modelName);
        if (hit.isPresent()) {
            if (allStillPublic(hit.get().sentPostIds())) {
                meters.counter("answer_cache", "result", "hit").increment();
                return hit.get().response().asCached();
            }
            meters.counter("answer_cache", "result", "stale").increment();
            cache.evict(query, modelName); // a source was removed or made private since: rebuild from what is visible now
        } else {
            meters.counter("answer_cache", "result", "miss").increment();
        }
        Outcome outcome = compute(query, model);
        AnswerStatus status = outcome.response().status();
        if (status == AnswerStatus.ANSWERED || status == AnswerStatus.NO_ANSWER) {
            cache.put(query, modelName, new AnswerCache.Entry(outcome.response(), outcome.sentPostIds()));
        }
        return outcome.response();
    }

    private Outcome compute(String query, AnswerLlm model) {
        List<AnswerCandidate> posts;
        try {
            Optional<List<AnswerCandidate>> retrieved = retrieve(query);
            if (retrieved.isEmpty()) {
                return Outcome.of(AnswerResponse.unavailable()); // no semantic path at all (indexing is off)
            }
            posts = retrieved.get();
        } catch (RuntimeException e) {
            log.warn("answer: retrieval failed ({})", e.toString());
            return Outcome.of(AnswerResponse.unavailable());
        }
        if (posts.isEmpty()) {
            return Outcome.of(AnswerResponse.noAnswer(model.modelName())); // nothing relevant: the model is not called
        }
        List<Long> sent = posts.stream().map(AnswerCandidate::postId).toList();
        AnswerPrompt.Built prompt = AnswerPrompt.build(query, posts, properties.maxBodyChars());
        String raw;
        try {
            raw = model.complete(prompt.system(), prompt.user());
        } catch (RuntimeException e) {
            log.warn("answer: the model call failed ({})", e.toString());
            return Outcome.of(AnswerResponse.unavailable());
        }
        AnswerResponse response = AnswerPostProcessor.process(raw, posts)
                .map(p -> AnswerResponse.answered(p.answer(), p.sources(), model.modelName()))
                .orElseGet(() -> AnswerResponse.noAnswer(model.modelName()));
        return new Outcome(response, sent);
    }

    /** True when every post is still visible to an anonymous reader (public community, not deleted, not removed). */
    private boolean allStillPublic(List<Long> postIds) {
        if (postIds.isEmpty()) {
            return true;
        }
        try {
            long visible = jdbc.sql("SELECT COUNT(*) FROM posts p JOIN communities c ON c.id = p.community_id WHERE p.id IN (:ids) AND "
                            + PostVisibility.where())
                    .param("ids", postIds).param("viewer", PostVisibility.viewerParam(null))
                    .query(Long.class).single();
            return visible == postIds.size();
        } catch (RuntimeException e) {
            log.warn("answer: could not re-check cached sources ({}), rebuilding", e.toString());
            return false;
        }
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

    private record Row(long id, String title, String body, String communitySlug, String authorName, Instant createdAt) {
    }
}
