package com.community.discussion.community;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/**
 * Communities are seeded by Flyway (V3) and have no create/edit UI, so the entity is read-only:
 * Hibernate ignores updates to an {@link Immutable} entity.
 */
@Entity
@Immutable
@Table(name = "communities")
public class Community {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "slug", nullable = false, length = 50)
    private String slug;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** NULL for the seeded communities, which therefore can never be deleted through the API. */
    @Column(name = "owner_id")
    private Long ownerId;

    /** Fixed at creation and never updated (the column is not updatable). PUBLIC or PRIVATE. */
    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, updatable = false)
    private Visibility visibility = Visibility.PUBLIC;

    /** Soft delete. Set by plain SQL; the row (and so the slug) is kept forever. */
    @Column(name = "deleted_at", insertable = false, updatable = false)
    private Instant deletedAt;

    protected Community() {
        // for JPA
    }

    /** A new user-created community; only the insert is ever written through JPA. */
    public Community(String slug, String name, String description, Long ownerId, Visibility visibility, Instant createdAt) {
        this.visibility = visibility;
        this.slug = slug;
        this.name = name;
        this.description = description;
        this.ownerId = ownerId;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Visibility getVisibility() {
        return visibility;
    }

    public boolean isPrivate() {
        return visibility == Visibility.PRIVATE;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
