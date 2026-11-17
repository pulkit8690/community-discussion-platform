package com.community.discussion.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    /** The argument must already be normalized (trimmed, lower-case). */
    Optional<User> findByEmail(String email);
}
