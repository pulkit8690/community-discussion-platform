package com.community.discussion.community;

import com.community.discussion.support.AbstractIntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The entities are real and validated against the Flyway schema (ddl-auto=validate), and Community is read-only. */
class CommunityEntityTest extends AbstractIntegrationTest {

    @Autowired
    private EntityManager em;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Environment environment;

    @Test
    void schemaValidationIsOn() {
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
    }

    @Test
    void theSeededCommunitiesAreReadThroughJpa() {
        List<Community> communities = tx.execute(status ->
                em.createQuery("select c from Community c order by c.slug", Community.class).getResultList());

        assertThat(communities).extracting(Community::getSlug)
                .containsExactly("ai-search", "databases", "java", "messaging", "spring-boot");
        assertThat(communities).allSatisfy(c -> {
            assertThat(c.getId()).isNotNull();
            assertThat(c.getName()).isNotBlank();
            assertThat(c.getCreatedAt()).isNotNull();
        });
    }

    @Test
    void aChangeToACommunityIsNeverWrittenBack() {
        tx.executeWithoutResult(status -> {
            Community java = em.createQuery("select c from Community c where c.slug = 'java'", Community.class)
                    .getSingleResult();
            ReflectionTestUtils.setField(java, "name", "HACKED");
            em.flush();
        });

        String name = jdbc.sql("SELECT name FROM communities WHERE slug = 'java'").query(String.class).single();
        assertThat(name).isEqualTo("Java");
    }
}
