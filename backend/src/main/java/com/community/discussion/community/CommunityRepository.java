package com.community.discussion.community;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Communities are created through the API and deleted softly (plain SQL), never updated through JPA: the entity is
 * {@code @Immutable}. The find methods return deleted communities too, so callers decide what a deleted one means
 * (404 almost everywhere, but a deleted slug stays reserved for creation).
 */
public interface CommunityRepository extends Repository<Community, Long> {

    /** Only communities that have not been deleted, by name. */
    List<Community> findAllByDeletedAtIsNullOrderByNameAsc();

    Optional<Community> findBySlug(String slug);

    Optional<Community> findById(Long id);

    Community save(Community community);
}
