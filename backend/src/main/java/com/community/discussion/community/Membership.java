package com.community.discussion.community;

/** One user's row in a community: the role, and whether it is a real membership (ACTIVE) or a join request (PENDING). */
public record Membership(MemberRole role, MemberStatus status) {

    public boolean isActive() {
        return status == MemberStatus.ACTIVE;
    }

    /** OWNER or ADMIN, and active: may manage members, join requests and (later) reports. */
    public boolean isLeader() {
        return isActive() && (role == MemberRole.OWNER || role == MemberRole.ADMIN);
    }
}
