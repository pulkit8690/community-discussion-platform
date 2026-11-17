package com.community.discussion.community;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/** Read-only: communities are seeded by Flyway and the entity is {@code @Immutable}. */
public interface CommunityRepository extends Repository<Community, Long> {

    List<Community> findAllByOrderByNameAsc();

    Optional<Community> findBySlug(String slug);
}
