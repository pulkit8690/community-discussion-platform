package com.community.discussion.support;

import com.jayway.jsonpath.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Helpers for tests of posts, comments and replies. Slugs are the ones Flyway seeds (V3). */
public abstract class AbstractContentTest extends AbstractAuthTest {

    protected static final String SLUG = "java";

    @Autowired
    protected JdbcClient jdbc;

    protected ResultActions postAs(String token, String path, String jsonBody) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).characterEncoding(StandardCharsets.UTF_8)
                .content(jsonBody.getBytes(StandardCharsets.UTF_8));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request);
    }

    protected ResultActions getPost(long id) throws Exception {
        return mvc.perform(get("/api/posts/" + id));
    }

    /** The thread with an explicit comment sort (the default is best, which ranks by votes, not by the raw score column). */
    protected ResultActions getPost(long id, String commentSort) throws Exception {
        return mvc.perform(get("/api/posts/" + id).param("commentSort", commentSort));
    }

    protected static String postBody(String title, String body) {
        return "{\"title\":" + quote(title) + ",\"body\":" + quote(body) + "}";
    }

    protected static String commentBody(String body) {
        return "{\"body\":" + quote(body) + "}";
    }

    protected long createPost(Session author, String title, String body) throws Exception {
        return createPostIn(SLUG, author, title, body);
    }

    protected long createPostIn(String communitySlug, Session author, String title, String body) throws Exception {
        String response = body(postAs(author.token(), "/api/communities/" + communitySlug + "/posts", postBody(title, body))
                .andExpect(status().isCreated()).andReturn());
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    protected long addComment(Session author, long postId, String body) throws Exception {
        String response = body(postAs(author.token(), "/api/posts/" + postId + "/comments", commentBody(body))
                .andExpect(status().isCreated()).andReturn());
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    protected long addReply(Session author, long commentId, String body) throws Exception {
        String response = body(postAs(author.token(), "/api/comments/" + commentId + "/replies", commentBody(body))
                .andExpect(status().isCreated()).andReturn());
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    protected int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }
}
