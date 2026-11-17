package com.community.discussion.support;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Helpers for vote tests: users, targets, PUTs, and a "release all threads at once" runner. */
public abstract class AbstractVoteTest extends AbstractContentTest {

    /** A target a test votes on: "posts" or "comments" in the URL, and the votes.target_type value. */
    public record Target(String urlSegment, String type, long id) {
        String path() {
            return "/api/" + urlSegment + "/" + id + "/vote";
        }

        String table() {
            return urlSegment;
        }
    }

    public record Outcome(int status, String body) {
    }

    protected Target post(long id) {
        return new Target("posts", "POST", id);
    }

    protected Target comment(long id) {
        return new Target("comments", "COMMENT", id);
    }

    protected ResultActions putVote(String token, Target target, String rawJson) throws Exception {
        var request = put(target.path()).contentType(MediaType.APPLICATION_JSON).characterEncoding(StandardCharsets.UTF_8)
                .content(rawJson.getBytes(StandardCharsets.UTF_8));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request);
    }

    protected ResultActions putVote(String token, Target target, int value) throws Exception {
        return putVote(token, target, "{\"value\":" + value + "}");
    }

    protected Outcome vote(String token, Target target, int value) throws Exception {
        var result = putVote(token, target, value).andReturn();
        return new Outcome(result.getResponse().getStatus(), body(result));
    }

    protected List<Session> sessions(int count) throws Exception {
        List<Session> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(registerAndLogin());
        }
        return list;
    }

    /** The stored vote of a user on a target, or null when there is no row. */
    protected Integer storedVote(long userId, Target target) {
        return jdbc.sql("SELECT value FROM votes WHERE user_id = :u AND target_type = :t AND target_id = :id")
                .param("u", userId).param("t", target.type()).param("id", target.id())
                .query(Integer.class).optional().orElse(null);
    }

    protected int rowsFor(Target target) {
        return jdbc.sql("SELECT COUNT(*) FROM votes WHERE target_type = :t AND target_id = :id")
                .param("t", target.type()).param("id", target.id()).query(Integer.class).single();
    }

    protected int scoreOf(Target target) {
        return jdbc.sql("SELECT score FROM " + target.table() + " WHERE id = :id")
                .param("id", target.id()).query(Integer.class).single();
    }

    protected static int scoreIn(Outcome outcome) {
        return ((Number) JsonPath.read(outcome.body(), "$.score")).intValue();
    }

    protected static int myVoteIn(Outcome outcome) {
        return ((Number) JsonPath.read(outcome.body(), "$.myVote")).intValue();
    }

    /**
     * Runs every task on its own thread, released together by a latch so they really overlap, and returns the
     * results in task order. A task that throws fails the test with its exception.
     */
    protected <T> List<T> inParallel(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return task.call();
                }));
            }
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(120, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
