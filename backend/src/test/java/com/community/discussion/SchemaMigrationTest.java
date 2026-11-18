package com.community.discussion;

import com.community.discussion.support.AbstractIntegrationTest;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Checkpoint 2: the schema is exactly what the plan says, and its constraints really reject bad data.
 * (Hibernate's ddl-auto=validate has nothing to validate until the entities arrive in checkpoint 3.)
 * Constraint tests are @Transactional, so each rolls back and leaves the shared container clean.
 */
class SchemaMigrationTest extends AbstractIntegrationTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Flyway flyway;

    // ---- migrations -------------------------------------------------------------------------

    @Test
    void elevenMigrationsAreAppliedInOrder() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSize(11);
        assertThat(Arrays.stream(applied).map(m -> m.getVersion().getVersion()))
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11");
        assertThat(Arrays.stream(applied).map(MigrationInfo::getDescription))
                .containsExactly("users", "communities", "seed communities", "posts", "comments", "votes", "outbox",
                        "usernames soft delete community owner", "community visibility members", "edit remove report save hide", "vote counts");
        assertThat(Arrays.stream(applied).allMatch(m -> m.getState().isApplied())).isTrue();
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void exactlyTheExpectedTablesExist() {
        List<String> tables = jdbc.sql("""
                        SELECT table_name AS name FROM information_schema.tables
                        WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' ORDER BY table_name""")
                .query(String.class).list();
        assertThat(tables).containsExactly(
                "comments", "communities", "community_members", "flyway_schema_history", "hidden_posts", "outbox", "posts", "reports", "saved_items", "users", "votes");
    }

    @Test
    void communitiesAreSeeded() {
        List<String> slugs = jdbc.sql("SELECT slug FROM communities WHERE owner_id IS NULL ORDER BY slug").query(String.class).list();
        assertThat(slugs).containsExactly("ai-search", "databases", "java", "messaging", "spring-boot");
    }

    // ---- indexes: the exact set per table, so an unexpected auto-created index fails the test ------

    @Test
    void usersIndexes() {
        assertThat(indexes("users")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (id)",
                "uq_users_email unique BTREE (email)",
                "uq_users_username unique BTREE (username)");
    }

    @Test
    void communitiesIndexes() {
        assertThat(indexes("communities")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (id)",
                "uq_communities_slug unique BTREE (slug)",
                "idx_communities_owner non-unique BTREE (owner_id)");
    }

    @Test
    void communityMembersIndexesAndTheVisibilityColumn() {
        assertThat(indexes("community_members")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (community_id,user_id)",
                "idx_members_user non-unique BTREE (user_id)");
        assertThat(jdbc.sql("SELECT visibility FROM communities WHERE slug = 'java'").query(String.class).single()).isEqualTo("PUBLIC");
        assertThat(jdbc.sql("SELECT COLUMN_DEFAULT FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'communities' AND column_name = 'visibility'")
                .query(String.class).single()).isEqualTo("PUBLIC");
    }

    @Test
    void reportsSavedAndHiddenIndexes() {
        assertThat(indexes("reports")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (id)",
                "uq_reports_reporter_target unique BTREE (reporter_id,target_type,target_id)",
                "idx_reports_community_status non-unique BTREE (community_id,status,id)");
        assertThat(indexes("saved_items")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (user_id,target_type,target_id)",
                "idx_saved_user_created non-unique BTREE (user_id,created_at)");
        assertThat(indexes("hidden_posts")).containsExactlyInAnyOrder("PRIMARY unique BTREE (user_id,post_id)");
    }

    @Test
    void postsIndexes() {
        assertThat(indexes("posts")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (id)",
                "idx_posts_community_created non-unique BTREE (community_id,created_at)",
                "idx_posts_author non-unique BTREE (author_id)",
                "ft_posts_title_body non-unique FULLTEXT (title,body)");
    }

    @Test
    void commentsIndexes() {
        assertThat(indexes("comments")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (id)",
                "uq_comments_id_post unique BTREE (id,post_id)",
                "idx_comments_post_parent_created non-unique BTREE (post_id,parent_id,created_at)",
                "idx_comments_parent_post non-unique BTREE (parent_id,post_id)",
                "idx_comments_author non-unique BTREE (author_id)");
    }

    @Test
    void votesIndexes() {
        assertThat(indexes("votes")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (user_id,target_type,target_id)");
    }

    @Test
    void outboxIndexes() {
        assertThat(indexes("outbox")).containsExactlyInAnyOrder(
                "PRIMARY unique BTREE (id)",
                "idx_outbox_published_id non-unique BTREE (published,id)");
    }

    // ---- constraints ------------------------------------------------------------------------

    @Test
    @Transactional
    void emailIsUniqueCaseInsensitively() {
        insertUser("Dup@Example.com");
        assertThatThrownBy(() -> insertUser("dup@example.COM")).hasStackTraceContaining("uq_users_email");
    }

    @Test
    @Transactional
    void voteValueMustBePlusOrMinusOne() {
        long user = insertUser(uniqueEmail());
        insertVote(user, 1L, 1);
        insertVote(user, 2L, -1);
        assertThatThrownBy(() -> insertVote(user, 3L, 0)).hasStackTraceContaining("ck_votes_value");
        assertThatThrownBy(() -> insertVote(user, 4L, 2)).hasStackTraceContaining("ck_votes_value");
    }

    @Test
    @Transactional
    void oneVotePerUserAndTarget() {
        long user = insertUser(uniqueEmail());
        insertVote(user, 10L, 1);
        assertThatThrownBy(() -> insertVote(user, 10L, -1)).hasStackTraceContaining("Duplicate entry");
        // a different target type with the same id is a different target
        jdbc.sql("INSERT INTO votes (user_id, target_type, target_id, value) VALUES (:u, 'COMMENT', 10, 1)")
                .param("u", user).update();
    }

    @Test
    @Transactional
    void aReplyMustBelongToTheSamePostAsItsParent() {
        long user = insertUser(uniqueEmail());
        long community = jdbc.sql("SELECT id FROM communities WHERE slug = 'java'").query(Long.class).single();
        long post1 = insertPost(community, user, "first");
        long post2 = insertPost(community, user, "second");

        long topLevel = insertComment(post1, null, user);          // NULL parent: allowed
        insertComment(post1, topLevel, user);                      // reply on the same post: allowed
        assertThatThrownBy(() -> insertComment(post2, topLevel, user)) // reply claiming another post: rejected
                .hasStackTraceContaining("fk_comments_parent_same_post");
    }

    @Test
    @Transactional
    void aPostNeedsAnExistingCommunityAndAuthor() {
        long user = insertUser(uniqueEmail());
        assertThatThrownBy(() -> insertPost(987_654L, user, "orphan")).hasStackTraceContaining("fk_posts_community");
        long community = jdbc.sql("SELECT id FROM communities WHERE slug = 'java'").query(Long.class).single();
        assertThatThrownBy(() -> insertPost(community, 987_654L, "orphan")).hasStackTraceContaining("fk_posts_author");
    }

    @Test
    @Transactional
    void scoreDefaultsToZero() {
        long user = insertUser(uniqueEmail());
        long community = jdbc.sql("SELECT id FROM communities WHERE slug = 'java'").query(Long.class).single();
        long post = insertPost(community, user, "t");
        int score = jdbc.sql("SELECT score FROM posts WHERE id = :id").param("id", post).query(Integer.class).single();
        assertThat(score).isZero();
    }

    @Test
    @Transactional
    void createdAtKeepsMilliseconds() {
        LocalDateTime t = LocalDateTime.of(2026, 1, 2, 3, 4, 5, 123_000_000);
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO users (email, username, password_hash, created_at) VALUES (:e, SUBSTRING(REPLACE(UUID(), '-', ''), 1, 18), 'x', :t)")
                .param("e", uniqueEmail()).param("t", t).update(kh);
        long id = kh.getKey().longValue();
        LocalDateTime back = jdbc.sql("SELECT created_at FROM users WHERE id = :id").param("id", id)
                .query(LocalDateTime.class).single();
        assertThat(back).isEqualTo(t);
    }

    // ---- time zone and search ---------------------------------------------------------------

    @Test
    void sessionTimeZoneIsForcedToUtcEvenWhenTheServerIsNot() {
        String server = jdbc.sql("SELECT @@global.time_zone").query(String.class).single();
        String session = jdbc.sql("SELECT @@session.time_zone").query(String.class).single();
        assertThat(server).as("the test server is deliberately not UTC").isEqualTo("+05:30");
        assertThat(session).as("the app's connections must be forced to UTC").isEqualTo("+00:00");
    }

    /** Not transactional: InnoDB FULLTEXT only sees committed rows. Cleans up after itself. */
    @Test
    void fullTextFindsACommittedPost() {
        String word = "zebrafish" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        long user = insertUser(uniqueEmail());
        long community = jdbc.sql("SELECT id FROM communities WHERE slug = 'java'").query(Long.class).single();
        long post = insertPost(community, user, "a title about " + word);
        try {
            List<Long> hits = jdbc.sql("""
                            SELECT id FROM posts
                            WHERE MATCH(title, body) AGAINST (:q IN NATURAL LANGUAGE MODE)""")
                    .param("q", word).query(Long.class).list();
            assertThat(hits).containsExactly(post);
        } finally {
            jdbc.sql("DELETE FROM posts WHERE id = :id").param("id", post).update();
            jdbc.sql("DELETE FROM users WHERE id = :id").param("id", user).update();
        }
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static String uniqueEmail() {
        return UUID.randomUUID() + "@example.com";
    }

    private long insertUser(String email) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO users (email, username, password_hash, created_at) VALUES (:e, SUBSTRING(REPLACE(UUID(), '-', ''), 1, 18), 'hash', :t)")
                .param("e", email).param("t", LocalDateTime.of(2026, 1, 1, 0, 0)).update(kh);
        return kh.getKey().longValue();
    }

    private long insertPost(long communityId, long authorId, String title) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO posts (community_id, author_id, title, body, created_at) VALUES (:c, :a, :t, 'body', :ts)")
                .param("c", communityId).param("a", authorId).param("t", title)
                .param("ts", LocalDateTime.of(2026, 1, 1, 0, 0)).update(kh);
        return kh.getKey().longValue();
    }

    private long insertComment(long postId, Long parentId, long authorId) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO comments (post_id, parent_id, author_id, body, created_at) VALUES (:p, :par, :a, 'c', :ts)")
                .param("p", postId).param("par", parentId).param("a", authorId)
                .param("ts", LocalDateTime.of(2026, 1, 1, 0, 0)).update(kh);
        return kh.getKey().longValue();
    }

    private void insertVote(long userId, long targetId, int value) {
        jdbc.sql("INSERT INTO votes (user_id, target_type, target_id, value) VALUES (:u, 'POST', :t, :v)")
                .param("u", userId).param("t", targetId).param("v", value).update();
    }

    /** "name unique|non-unique TYPE (col1,col2)" for every index on the table, as MySQL created them. */
    private List<String> indexes(String table) {
        return jdbc.sql("""
                        SELECT CONCAT(index_name, IF(non_unique = 0, ' unique ', ' non-unique '), index_type,
                                      ' (', GROUP_CONCAT(column_name ORDER BY seq_in_index SEPARATOR ','), ')') AS descr
                        FROM information_schema.statistics
                        WHERE table_schema = DATABASE() AND table_name = :t
                        GROUP BY index_name, non_unique, index_type""")
                .param("t", table).query(String.class).list();
    }
}
