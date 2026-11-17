package com.community.discussion.common;

import com.community.discussion.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Swagger UI and its resources are public (no token), and the API document declares the bearer scheme. */
class SwaggerUiTest extends AbstractIntegrationTest {

    @Test
    void theUiEntryPointRedirectsAndThePageAndItsAssetsLoadWithoutAToken() throws Exception {
        MvcResult entry = mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection()).andReturn();
        assertThat(entry.getResponse().getRedirectedUrl()).contains("/swagger-ui/index.html");

        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-ui.css")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk());
    }

    @Test
    void theApiDocumentDeclaresTheBearerSchemeAndTheNewEndpoints() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths['/api/communities']").exists())
                .andExpect(jsonPath("$.paths['/api/communities/{slug}/posts']").exists())
                .andExpect(jsonPath("$.paths['/api/posts/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/posts/{postId}/comments']").exists())
                .andExpect(jsonPath("$.paths['/api/comments/{commentId}/replies']").exists());
    }

    /**
     * The vote body is a JSON integer, and the server answers 400 to a string. The published schema must say so, or a
     * client generated from the document sends "1" and fails. (It once said string, because the field is typed Object.)
     */
    @Test
    void theVoteBodyIsPublishedAsAnIntegerEnumNotAString() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.VoteRequest.properties.value.type").value("integer"))
                .andExpect(jsonPath("$.components.schemas.VoteRequest.properties.value.enum",
                        org.hamcrest.Matchers.containsInAnyOrder(-1, 0, 1)));
    }
}
