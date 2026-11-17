package com.community.discussion.indexing;

/** The outbox event types the consumer understands, and the record header that carries the type to it. */
public final class PostEventTypes {

    /** Kafka record header holding the outbox event_type. A record without it is treated as post.created. */
    public static final String HEADER = "event-type";

    public static final String CREATED = "post.created";
    public static final String UPDATED = "post.updated";
    public static final String DELETED = "post.deleted";

    private PostEventTypes() {
    }
}
