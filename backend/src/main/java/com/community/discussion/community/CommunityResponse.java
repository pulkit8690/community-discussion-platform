package com.community.discussion.community;

import java.time.Instant;
import java.util.List;

/**
 * The public face of a community. {@code ownerId} and {@code ownerName} are null for the seeded communities, which nobody owns
 * and nobody can delete through the API. {@code memberCount} counts ACTIVE members, computed on read; {@code admins} lists
 * the usernames of the owner and the admins; {@code myMembership} is the caller's own row (role and status) and is null for an
 * anonymous caller or a user with no row.
 *
 * <p>In the community LIST a private community the caller is not an active member of appears by name only: no description,
 * owner, member count or admins (those fields are null or empty).
 */
public record CommunityResponse(long id, String slug, String name, String description, Instant createdAt,
                                Long ownerId, String ownerName, Visibility visibility, Integer memberCount,
                                List<String> admins, Membership myMembership) {
}
