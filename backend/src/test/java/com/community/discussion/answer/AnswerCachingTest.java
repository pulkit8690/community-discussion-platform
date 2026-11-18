package com.community.discussion.answer;

import com.community.discussion.indexing.QdrantIndex;
import com.community.discussion.support.AbstractIndexingTest;
import com.community.discussion.support.FakeAnswerLlm;
import com.community.discussion.support.FakeEmbeddingModel;
import com.community.discussion.support.RedisFreezer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The answer cache against real Redis, MySQL and Qdrant: a hit skips the model, and never serves a source that went private or was removed. */
class AnswerCachingTest extends AbstractIndexingTest {

    @Autowired
    private QdrantIndex qdrantIndex;
    @Autowired
    private FakeAnswerLlm llm;
    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("redis")
    private GenericContainer<?> redisContainer;

    @AfterEach
    void resetModel() {
        llm.reset();
    }

    private static final AtomicInteger NEXT_AXIS = new AtomicInteger(300);
    private final int axis = NEXT_AXIS.getAndAdd(2);

    private static String token() {
        return "tok" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
    }

    private float[] atAngle(double degrees) {
        float[] v = new float[FakeEmbeddingModel.DIMENSIONS];
        v[axis] = (float) Math.cos(Math.toRadians(degrees));
        v[axis + 1] = (float) Math.sin(Math.toRadians(degrees));
        return v;
    }

    private long indexedPostAt(Session author, String slug, String title, String body, double degrees) throws Exception {
        long id = createPostIn(slug, author, title, body);
        awaitIndexed(id);
        qdrantIndex.upsert(id, atAngle(degrees));
        return id;
    }

    /** A query text that is pinned to the axis; spelled differently it must still hit the same cache entry. */
    private String pinned(String text) {
        embedding.pin(text, atAngle(0));
        return text;
    }

    private ResultActions answer(String q) throws Exception {
        return mvc.perform(get("/api/search/answer").param("q", q));
    }

    @Test
    void theSecondRequestIsServedFromTheCacheWithoutCallingTheModelEvenSpelledDifferently() throws Exception {
        Session author = registerAndLogin();
        String base = "how to cache " + token();
        String q = pinned(base);
        embedding.pin(base.toUpperCase().replace(" ", "   "), atAngle(0)); // the cache key is the NORMALISED query
        indexedPostAt(author, "java", "Cache " + token(), "Use a TTL.", 0);
        llm.replyWith("Use a TTL [1].");

        answer(q).andExpect(jsonPath("$.status").value("ANSWERED")).andExpect(jsonPath("$.cached").value(false));
        answer(q).andExpect(jsonPath("$.status").value("ANSWERED")).andExpect(jsonPath("$.cached").value(true))
                .andExpect(jsonPath("$.answer").value("Use a TTL [1]."))
                .andExpect(jsonPath("$.sources", hasSize(1)));
        answer(base.toUpperCase().replace(" ", "   ")).andExpect(jsonPath("$.cached").value(true));
        assertThat(llm.callCount()).isEqualTo(1);
    }

    @Test
    void anUnavailableAnswerIsNotCachedSoTheNextRequestTriesAgain() throws Exception {
        Session author = registerAndLogin();
        String q = pinned("flaky " + token());
        indexedPostAt(author, "java", "Close " + token(), "body", 0);
        llm.failWith(new AnswerLlm.AnswerLlmException("boom", null));
        answer(q).andExpect(jsonPath("$.status").value("UNAVAILABLE"));
        llm.reset();
        llm.replyWith("It works [1].");
        answer(q).andExpect(jsonPath("$.status").value("ANSWERED")).andExpect(jsonPath("$.cached").value(false));
        assertThat(llm.callCount()).isEqualTo(1);
    }

    @Test
    void aNoAnswerFromTheModelIsCachedToo() throws Exception {
        Session author = registerAndLogin();
        String q = pinned("off topic " + token());
        indexedPostAt(author, "java", "Unrelated " + token(), "body", 0);
        llm.replyWith("NO_ANSWER");
        answer(q).andExpect(jsonPath("$.status").value("NO_ANSWER")).andExpect(jsonPath("$.cached").value(false));
        answer(q).andExpect(jsonPath("$.status").value("NO_ANSWER")).andExpect(jsonPath("$.cached").value(true));
        assertThat(llm.callCount()).isEqualTo(1);
    }

    @Test
    void aCachedAnswerIsDroppedAndRebuiltWhenASourceIsRemovedAfterwards() throws Exception {
        Session author = registerAndLogin();
        String q = pinned("revalidate " + token());
        String keep = token(), gone = token();
        long kept = indexedPostAt(author, "java", "Keep " + keep, "keep body " + keep, 10);
        long removed = indexedPostAt(author, "java", "Gone " + gone, "gone body " + gone, 0);
        llm.replyWith("Both say so [1][2].");

        answer(q).andExpect(jsonPath("$.sources", hasSize(2))).andExpect(jsonPath("$.cached").value(false));
        answer(q).andExpect(jsonPath("$.cached").value(true));
        assertThat(llm.callCount()).isEqualTo(1);

        jdbc.sql("UPDATE posts SET removed_at = UTC_TIMESTAMP(3) WHERE id = :id").param("id", removed).update();
        answer(q).andExpect(jsonPath("$.cached").value(false))
                .andExpect(jsonPath("$.sources[?(@.postId == " + removed + ")]").isEmpty())
                .andExpect(jsonPath("$.sources[?(@.postId == " + kept + ")]").isNotEmpty());
        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(llm.lastCall().user()).contains(keep).doesNotContain(gone);
    }

    @Test
    void aCachedAnswerIsDroppedWhenASourceCommunityTurnsPrivate() throws Exception {
        Session author = registerAndLogin();
        String q = pinned("turns private " + token());
        String slug = "c_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        postAs(author.token(), "/api/communities", "{\"slug\":\"" + slug + "\",\"name\":\"Soon private\"}").andExpect(status().isCreated());
        String secret = token();
        long post = indexedPostAt(author, slug, "Was public " + secret, "body " + secret, 0);
        llm.replyWith("From it [1].");

        answer(q).andExpect(jsonPath("$.sources[0].postId").value(post));
        jdbc.sql("UPDATE communities SET visibility = 'PRIVATE' WHERE slug = :s").param("s", slug).update();
        llm.reset();
        llm.replyWith("From others [1].");
        answer(q).andExpect(jsonPath("$.cached").value(false)).andExpect(jsonPath("$.sources[?(@.postId == " + post + ")]").isEmpty());
        if (llm.callCount() > 0) {
            assertThat(llm.lastCall().user()).doesNotContain(secret);
        }
    }

    @Test
    void whenRedisIsFrozenTheAnswerStillWorksJustUncached() throws Exception {
        Session author = registerAndLogin();
        String q = pinned("frozen redis " + token());
        indexedPostAt(author, "java", "Close " + token(), "body", 0);
        llm.replyWith("Fine [1].");
        answer(q).andExpect(jsonPath("$.status").value("ANSWERED")); // connects Lettuce

        RedisFreezer freezer = new RedisFreezer(redisContainer);
        freezer.freeze();
        try {
            long t0 = System.nanoTime();
            answer(q).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANSWERED")).andExpect(jsonPath("$.cached").value(false));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assertThat(ms).as("a frozen Redis costs a few short timeouts, not a hang").isLessThan(3_000);
        } finally {
            freezer.thaw();
        }
    }
}
