package com.community.discussion.answer;

import com.community.discussion.indexing.QdrantIndex;
import com.community.discussion.support.AbstractIndexingTest;
import com.community.discussion.support.FakeAnswerLlm;
import com.community.discussion.support.FakeEmbeddingModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * The retry for an uncited reply through the real endpoint (real MySQL, Redis and Qdrant; fake embeddings and fake model).
 * What only the full stack can show: the per-user rate limit is charged ONCE per request even when the model is called twice,
 * and the short cache TTL really lands on the Redis key.
 */
class AnswerRetryTest extends AbstractIndexingTest {

    private static final String UNCITED = "Cache the first page for about 45 seconds and delete the key on a new post.";
    private static final String CITED = "Cache the first page for about 45 seconds [1].";

    @Autowired
    private QdrantIndex qdrantIndex;
    @Autowired
    private FakeAnswerLlm llm;
    @Autowired
    private StringRedisTemplate redis;

    @AfterEach
    void resetModel() {
        llm.reset();
    }

    private static final AtomicInteger NEXT_AXIS = new AtomicInteger(340); // below the 384 dimensions, away from the axes the other answer tests use (0s, 200s, 300s)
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

    /** A query pinned to this test's axis and one public post indexed right next to it. */
    private String queryWithOnePublicPost() throws Exception {
        Session author = registerAndLogin();
        String q = "retry question " + token();
        embedding.pin(q, atAngle(0));
        long id = createPostIn("java", author, "Feed caching " + token(), "Keep page one in Redis for 45 seconds.");
        awaitIndexed(id);
        qdrantIndex.upsert(id, atAngle(0));
        return q;
    }

    private ResultActions answer(String q) throws Exception {
        return mvc.perform(get("/api/search/answer").param("q", q));
    }

    /** Everything the limiter has counted for the test client (MockMvc calls from 127.0.0.1), across minute windows. */
    private long rateLimitCount() {
        Set<String> keys = redis.keys("answer:rl:ip:127.0.0.1:*");
        long total = 0;
        if (keys != null) {
            for (String key : keys) {
                String value = redis.opsForValue().get(key);
                total += value == null ? 0 : Long.parseLong(value);
            }
        }
        return total;
    }

    private Long ttlSeconds(String q) {
        return redis.getExpire(AnswerCache.key(q, FakeAnswerLlm.MODEL));
    }

    // ---- uncited, then cited ---------------------------------------------------------------------------------

    @Test
    void anUncitedReplyIsRetriedOnceAndTheCitedAnswerIsReturnedAndCachedNormally() throws Exception {
        String q = queryWithOnePublicPost();
        llm.replySequence(UNCITED, CITED);
        long before = rateLimitCount();

        answer(q).andExpect(jsonPath("$.status").value("ANSWERED"))
                .andExpect(jsonPath("$.answer").value(CITED))
                .andExpect(jsonPath("$.sources", hasSize(1)))
                .andExpect(jsonPath("$.cached").value(false));

        assertThat(llm.callCount()).as("the model was called twice").isEqualTo(2);
        assertThat(llm.calls().get(1).user()).endsWith("\n\n" + AnswerPrompt.RETRY_INSTRUCTION);
        assertThat(llm.calls().get(0).user()).doesNotContain(AnswerPrompt.RETRY_INSTRUCTION);
        assertThat(rateLimitCount() - before).as("one HTTP request is one unit of the per-user limit, whatever the model calls").isEqualTo(1);
        assertThat(ttlSeconds(q)).as("a grounded answer is cached for the normal ten minutes").isGreaterThan(300);

        answer(q).andExpect(jsonPath("$.cached").value(true)); // the cached answer needs no model call at all
        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(rateLimitCount() - before).as("the cache hit is one more request").isEqualTo(2);
    }

    // ---- uncited, then uncited ---------------------------------------------------------------------------------

    @Test
    void aReplyThatStaysUncitedIsNoAnswerAfterExactlyTwoCallsAndIsCachedForOnlyThirtySeconds() throws Exception {
        String q = queryWithOnePublicPost();
        llm.replySequence(UNCITED, UNCITED, CITED); // the third reply would be fine: it must never be asked for
        long before = rateLimitCount();

        answer(q).andExpect(jsonPath("$.status").value("NO_ANSWER"))
                .andExpect(jsonPath("$.answer").doesNotExist())
                .andExpect(jsonPath("$.sources", hasSize(0)));

        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(rateLimitCount() - before).isEqualTo(1);
        assertThat(ttlSeconds(q)).as("short TTL, not the ten minutes of a genuine NO_ANSWER").isBetween(1L, 30L);

        // within those 30 s the same question is served from the cache without calling the model again
        answer(q).andExpect(jsonPath("$.status").value("NO_ANSWER")).andExpect(jsonPath("$.cached").value(true));
        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(rateLimitCount() - before).isEqualTo(2);

        // once the short entry is gone, the question is asked afresh (and this time the model cites)
        redis.delete(AnswerCache.key(q, FakeAnswerLlm.MODEL));
        llm.reset();
        llm.replySequence(CITED);
        answer(q).andExpect(jsonPath("$.status").value("ANSWERED"));
        assertThat(llm.callCount()).isEqualTo(1);
    }

    // ---- what is not retried ----------------------------------------------------------------------------------------

    @Test
    void aGenuineNoAnswerIsNotRetriedAndKeepsTheNormalTtl() throws Exception {
        String q = queryWithOnePublicPost();
        llm.replySequence("NO_ANSWER", CITED);
        long before = rateLimitCount();

        answer(q).andExpect(jsonPath("$.status").value("NO_ANSWER"));

        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(rateLimitCount() - before).isEqualTo(1);
        assertThat(ttlSeconds(q)).as("a real refusal is cached for the normal ten minutes").isGreaterThan(300);
    }

    @Test
    void aModelErrorOnTheFirstCallIsNotRetriedAndNothingIsCached() throws Exception {
        String q = queryWithOnePublicPost();
        llm.replySequence(new AnswerLlm.AnswerLlmException("http 500", null), CITED);
        long before = rateLimitCount();

        answer(q).andExpect(jsonPath("$.status").value("UNAVAILABLE"));

        assertThat(llm.callCount()).isEqualTo(1);
        assertThat(rateLimitCount() - before).isEqualTo(1);
        assertThat(redis.hasKey(AnswerCache.key(q, FakeAnswerLlm.MODEL))).isFalse();
    }

    @Test
    void aRetryThatErrorsIsUnavailableAndNothingIsCached() throws Exception {
        String q = queryWithOnePublicPost();
        llm.replySequence(UNCITED, new AnswerLlm.AnswerLlmException("http 429", null));
        long before = rateLimitCount();

        answer(q).andExpect(jsonPath("$.status").value("UNAVAILABLE"));

        assertThat(llm.callCount()).isEqualTo(2);
        assertThat(rateLimitCount() - before).isEqualTo(1);
        assertThat(redis.hasKey(AnswerCache.key(q, FakeAnswerLlm.MODEL))).isFalse();
    }
}
