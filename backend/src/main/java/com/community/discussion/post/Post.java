package com.community.discussion.post;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * The author and community are plain id columns, not associations: nothing here ever loads a User,
 * so no user field (email included) can leak into a response through this entity.
 */
@Entity
@Table(name = "posts")
public class Post {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "community_id", nullable = false, updatable = false)
    private Long communityId;

    @Column(name = "author_id", nullable = false, updatable = false)
    private Long authorId;

    @Column(name = "title", nullable = false, length = 300)
    private String title;

    // MySQL TEXT; without this Hibernate expects VARCHAR and schema validation fails
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "body", nullable = false)
    private String body;

    /**
     * Read-only on purpose (plan v3.2): the score changes only through {@code UPDATE posts SET score = score + :delta},
     * so a JPA save must never write a stale value back. The DB default (0) fills it on insert; on a freshly
     * created entity this field is the Java default 0, which is the same value.
     */
    @Column(name = "score", nullable = false, insertable = false, updatable = false)
    private int score;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Set by the soft-delete statement (plain SQL, never by a JPA save), so it is read-only here. */
    @Column(name = "deleted_at", insertable = false, updatable = false)
    private Instant deletedAt;

    /** Set by the moderator-removal statement (plain SQL), read-only here. */
    @Column(name = "removed_at", insertable = false, updatable = false)
    private Instant removedAt;

    /** Set by the body-edit statement (plain SQL), read-only here. */
    @Column(name = "edited_at", insertable = false, updatable = false)
    private Instant editedAt;

    protected Post() {
        // for JPA
    }

    public Post(Long communityId, Long authorId, String title, String body, Instant createdAt) {
        this.communityId = communityId;
        this.authorId = authorId;
        this.title = title;
        this.body = body;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getCommunityId() {
        return communityId;
    }

    public Long getAuthorId() {
        return authorId;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public int getScore() {
        return score;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public Instant getRemovedAt() {
        return removedAt;
    }

    public boolean isRemoved() {
        return removedAt != null;
    }

    public Instant getEditedAt() {
        return editedAt;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
