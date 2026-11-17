package com.community.discussion.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Exactly one allowed browser origin (the Angular app). */
@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(String allowedOrigin) {
}
