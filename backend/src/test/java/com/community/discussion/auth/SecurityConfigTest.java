package com.community.discussion.auth;

import com.community.discussion.support.AbstractAuthTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsStringIgnoringCase;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SecurityConfigTest extends AbstractAuthTest {

    private static final String ANGULAR = "http://localhost:4200";

    // ---- CORS ---------------------------------------------------------------------------------

    @Test
    void preflightIsAllowedForTheAngularOrigin() throws Exception {
        mvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, ANGULAR)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type,authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ANGULAR))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsStringIgnoringCase("POST")))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsStringIgnoringCase("authorization")))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void preflightIsDeniedForAnyOtherOrigin() throws Exception {
        MvcResult result = mvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    @Test
    void anActualRequestFromAnotherOriginIsRejectedAndGetsNoCorsHeaders() throws Exception {
        MvcResult result = mvc.perform(get("/actuator/health").header(HttpHeaders.ORIGIN, "http://evil.example"))
                .andExpect(status().isForbidden())
                .andReturn();
        assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    @Test
    void anActualRequestFromTheAngularOriginGetsTheAllowOriginHeader() throws Exception {
        mvc.perform(get("/actuator/health").header(HttpHeaders.ORIGIN, ANGULAR))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ANGULAR));
    }

    // ---- public and private routes ------------------------------------------------------------

    @Test
    void apiDocsAreReachableWithoutAToken() throws Exception {
        MvcResult result = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.paths['/api/auth/register']").exists())
                .andExpect(jsonPath("$.paths['/api/auth/login']").exists())
                .andExpect(jsonPath("$.paths['/api/me']").exists())
                .andReturn();
        // the published contract has no password-hash field anywhere
        assertThat(body(result)).doesNotContainIgnoringCase("passwordHash").doesNotContainIgnoringCase("password_hash");
    }

    @Test
    void healthIsReachableWithoutAToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    /** The public GET matchers are in place: those paths are not 401/403 (a missing resource is a 404). */
    @ParameterizedTest
    @ValueSource(strings = {"/api/communities", "/api/communities/java", "/api/communities/java/feed", "/api/posts/1", "/api/search", "/api/popular",
            "/api/users/nobody", "/api/users/nobody/posts", "/api/users/nobody/comments"})
    void publicGetPathsAreNotBlockedBySecurity(String path) throws Exception {
        int status = mvc.perform(get(path)).andReturn().getResponse().getStatus();
        assertThat(status).as(path).isNotIn(401, 403);
    }

    /** Everything that is not explicitly public needs a token, including paths that do not exist (deny by default). */
    @ParameterizedTest
    @ValueSource(strings = {"/api/me", "/api/feed/home", "/api/nope", "/api/communities/java/posts", "/api/communities/java/members", "/api/communities/java/join-requests",
            "/api/communities/java/feed/extra", "/api/posts/1/comments", "/api/posts/1/vote",
            "/actuator/info", "/actuator/metrics"})
    void everythingElseNeedsAToken(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    @Test
    void writesNeedATokenEvenOnPathsWhoseGetIsPublic() throws Exception {
        mvc.perform(post("/api/posts/1/comments").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/posts/1/vote").contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/communities/java/posts").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/communities").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/communities/java/membership")).andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/communities/java/membership")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/communities/java/join-requests/someone").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
    }

    @Test
    void anAuthenticatedRequestToAnUnknownPathIs404AsAProblemDetail() throws Exception {
        Session session = registerAndLogin();
        mvc.perform(get("/api/nope").header(HttpHeaders.AUTHORIZATION, "Bearer " + session.token()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404));
    }

    // ---- 401 vs 403 and method security -------------------------------------------------------

    @Test
    void anAuthenticatedUserWithoutTheAuthorityGets403AsAProblemDetail() throws Exception {
        Session session = registerAndLogin();

        mvc.perform(get("/api/test/admin").header(HttpHeaders.AUTHORIZATION, "Bearer " + session.token()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.detail").value("You do not have permission to access this resource."));
    }

    @Test
    void theSameEndpointWithoutAnyTokenIs401NotA403() throws Exception {
        mvc.perform(get("/api/test/admin"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Unauthorized"));
    }

    // ---- stateless ----------------------------------------------------------------------------

    @Test
    void theApiNeverSetsASessionCookie() throws Exception {
        Session session = registerAndLogin();
        MvcResult login = login(session.email(), PASSWORD).andReturn();
        MvcResult me = me(session.token()).andReturn();

        assertThat(login.getResponse().getCookies()).isEmpty();
        assertThat(me.getResponse().getCookies()).isEmpty();
        assertThat(login.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(me.getRequest().getSession(false)).isNull();
    }

    @Test
    void httpMethodNotAllowedIsAProblemDetailToo() throws Exception {
        // DELETE on a public auth path: authenticated check first (401), then the 405 for a logged-in caller
        Session session = registerAndLogin();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .request(HttpMethod.DELETE, "/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + session.token()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
