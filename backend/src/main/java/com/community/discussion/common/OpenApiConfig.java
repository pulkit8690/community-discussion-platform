package com.community.discussion.common;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the bearer-token scheme so Swagger UI's "Authorize" button can send the JWT from
 * {@code POST /api/auth/login}. The requirement is global, which only means the UI attaches the token
 * once you authorize; public endpoints ignore it.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    private static final String BEARER = "bearerAuth";

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info().title("Community Discussion Platform API").version("0.1.0"))
                .components(new Components().addSecuritySchemes(BEARER,
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }

    /**
     * VoteRequest.value is typed Object on purpose (so Jackson cannot quietly coerce 1.5 or "1" to 1), and swagger-core
     * turns the allowable values of such a field into the STRINGS "-1", "0", "1". The server accepts only a JSON integer,
     * so the enum is replaced with real integers after generation.
     */
    @Bean
    OpenApiCustomizer voteValueIsAnIntegerEnum() {
        return openApi -> {
            Schema<?> voteRequest = openApi.getComponents().getSchemas().get("VoteRequest");
            if (voteRequest != null && voteRequest.getProperties() != null) {
                @SuppressWarnings("unchecked")
                Schema<Object> value = voteRequest.getProperties().get("value");
                if (value != null) {
                    value.setType("integer");
                    value.setEnum(java.util.List.of(-1, 0, 1));
                }
            }
        };
    }
}
