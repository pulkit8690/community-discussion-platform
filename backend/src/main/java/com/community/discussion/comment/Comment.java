package com.community.discussion.comment;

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
 * A top-level comment has {@code parentId == null}; a reply has the top-level comment's id there and the same
 * {@code postId} as its parent (the composite FK in V5 enforces that). Plain id columns, no associations.
 */
@Entity
@Table(name = "comments")
public class Comment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "post_id", nullable = false, updatable = false)
    private Long postId;

    @Column(name = "parent_id", updatable = false)
    private Long parentId;

    @Column(name = "author_id", nullable = false, updatable = false)
    private Long authorId;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "body", nullable = false)
    private String body;

    /** Read-only for the same reason as {@code Post.score}: it moves only by SQL deltas. */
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

    protected Comment() {
        // for JPA
    }

    public Comment(Long postId, Long parentId, Long authorId, String body, Instant createdAt) {
        this.postId = postId;
        this.parentId = parentId;
        this.authorId = authorId;
        this.body = body;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getPostId() {
        return postId;
    }

    public Long getParentId() {
        return parentId;
    }

    public Long getAuthorId() {
        return authorId;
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
