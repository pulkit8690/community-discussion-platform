package com.community.discussion.auth;

import java.util.Locale;

/** The one place an email is normalized: before it is validated, stored, or looked up. */
public final class Emails {

    private Emails() {
    }

    /** Trim and lower-case ({@link Locale#ROOT}, so the result does not depend on the server locale). */
    public static String normalize(String raw) {
        return raw == null ? null : raw.trim().toLowerCase(Locale.ROOT);
    }
}
