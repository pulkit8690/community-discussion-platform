package com.community.discussion.admin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The shared deploy-time secret for operator endpoints (reindex, metrics): header {@code X-Admin-Key} must equal
 * {@code ADMIN_KEY}. It is a key, not a role: nobody has an ADMIN account. Unset means those endpoints are off.
 */
@ConfigurationProperties("app.admin")
public record AdminProperties(@DefaultValue("") String key) {

    public boolean enabled() {
        return !key.isBlank();
    }

    /** Never prints the key, even by accident in a log line. */
    @Override
    public String toString() {
        return "AdminProperties[key=" + (enabled() ? "<set>" : "<unset>") + "]";
    }
}
