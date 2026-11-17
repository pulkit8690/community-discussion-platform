package com.community.discussion.user;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Looks up what may be shown about a user: the username, and nothing else (never the email). */
@Component
public class UserDirectory {

    private final JdbcClient jdbc;

    public UserDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String usernameOf(long userId) {
        return jdbc.sql("SELECT username FROM users WHERE id = :id").param("id", userId)
                .query(String.class).optional().orElse(null);
    }

    /** The id behind a username (usernames are unique ignoring case), or null. */
    public Long idOf(String username) {
        return jdbc.sql("SELECT id FROM users WHERE username = :u").param("u", username)
                .query(Long.class).optional().orElse(null);
    }

    /** Usernames for several users in one query; ids that do not exist are simply absent. */
    public Map<Long, String> usernamesOf(Collection<Long> userIds) {
        Map<Long, String> names = new HashMap<>();
        if (userIds.isEmpty()) {
            return names;
        }
        jdbc.sql("SELECT id, username FROM users WHERE id IN (:ids)").param("ids", userIds)
                .query((rs, n) -> {
                    names.put(rs.getLong("id"), rs.getString("username"));
                    return null;
                }).list();
        return names;
    }
}
