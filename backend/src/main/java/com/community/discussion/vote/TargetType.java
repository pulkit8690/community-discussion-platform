package com.community.discussion.vote;

/** What a vote points at. The table name is a constant from this enum, never request input, so it is safe in SQL text. */
public enum TargetType {
    POST("posts"),
    COMMENT("comments");

    private final String table;

    TargetType(String table) {
        this.table = table;
    }

    public String table() {
        return table;
    }
}
