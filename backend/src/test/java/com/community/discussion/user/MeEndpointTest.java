package com.community.discussion.user;

import com.community.discussion.support.AbstractAuthTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MeEndpointTest extends AbstractAuthTest {

    private static final Instant T0 = Instant.parse("2026-03-01T10:15:30Z");

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JwtEncoder appEncoder;

    @Test
    void returnsTheCurrentUsersIdEmailAndCreatedAtAndNothingElse() throws Exception {
        clock.set(T0);
        Session session = registerAndLogin();

        me(session.token())
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(session.id()))
                .andExpect(jsonPath("$.email").value(session.email()))
                .andExpect(jsonPath("$.username").value(session.username()))
                .andExpect(jsonPath("$.createdAt").value("2026-03-01T10:15:30Z"))
                .andExpect(jsonPath("$.*", hasSize(4)));
    }

    @Test
    void theRawJsonNeverContainsPasswordOrHash() throws Exception {
        Session session = registerAndLogin();
        String raw = body(me(session.token()).andReturn());

        assertThat(raw).doesNotContainIgnoringCase("password")
                .doesNotContainIgnoringCase("hash")
                .doesNotContain("$2a$").doesNotContain("$2b$").doesNotContain("$2y$");
        // and the stored hash is not a substring of the response either
        String storedHash = jdbc.sql("SELECT password_hash FROM users WHERE id = :id").param("id", session.id())
                .query(String.class).single();
        assertThat(raw).doesNotContain(storedHash);
    }

    @Test
    void noTokenIs401AsAProblemDetailWithABearerChallenge() throws Exception {
        mvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Authentication is required to access this resource."));
    }

    @Test
    void aTokenIsValidUntilItsExpiryAndRejectedAfter() throws Exception {
        clock.set(T0);
        Session session = registerAndLogin();

        clock.set(T0.plus(Duration.ofHours(24)).minusSeconds(1));
        me(session.token()).andExpect(status().isOk());

        clock.set(T0.plus(Duration.ofHours(24)).plusSeconds(1));
        me(session.token())
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Unauthorized"));
    }

    @Test
    void aTamperedSignatureIs401() throws Exception {
        Session session = registerAndLogin();
        String[] parts = session.token().split("\\.");
        // change the FIRST signature character: the last one carries unused padding bits and can be altered harmlessly
        char first = parts[2].charAt(0);
        String badSignature = (first == 'A' ? 'B' : 'A') + parts[2].substring(1);

        me(parts[0] + "." + parts[1] + "." + badSignature)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.title").value("Unauthorized"));
    }

    @Test
    void aTamperedPayloadIs401() throws Exception {
        Session victim = registerAndLogin();
        Session other = registerAndLogin();
        String[] parts = victim.token().split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String forged = payload.replace("\"sub\":\"" + victim.id() + "\"", "\"sub\":\"" + other.id() + "\"");
        assertThat(forged).isNotEqualTo(payload);
        String forgedPart = Base64.getUrlEncoder().withoutPadding().encodeToString(forged.getBytes(StandardCharsets.UTF_8));

        me(parts[0] + "." + forgedPart + "." + parts[2]).andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenSignedWithAnotherSecretIs401() throws Exception {
        Session session = registerAndLogin();
        JwtEncoder attacker = NimbusJwtEncoder
                .withSecretKey(new SecretKeySpec("an-attacker-secret-0123456789-abcdefghij".getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                .algorithm(MacAlgorithm.HS256).build();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(Long.toString(session.id()))
                .issuedAt(clock.instant()).expiresAt(clock.instant().plus(Duration.ofHours(1))).build();
        String forged = attacker.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims))
                .getTokenValue();

        me(forged).andExpect(status().isUnauthorized());
    }

    @Test
    void anUnsignedAlgNoneTokenIs401() throws Exception {
        Session session = registerAndLogin();
        String header = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"" + session.id() + "\",\"exp\":" + clock.instant().plusSeconds(3600).getEpochSecond() + "}")
                        .getBytes(StandardCharsets.UTF_8));

        me(header + "." + payload + ".").andExpect(status().isUnauthorized());
    }

    /** Properly signed by the app, but with no exp: must not be treated as an eternal token. */
    @Test
    void aValidlySignedTokenWithoutExpIs401() throws Exception {
        Session session = registerAndLogin();
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(Long.toString(session.id())).issuedAt(clock.instant()).build();
        String token = appEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims))
                .getTokenValue();

        me(token).andExpect(status().isUnauthorized());
    }

    @Test
    void aValidlySignedTokenWithANonNumericSubjectIs401() throws Exception {
        JwtClaimsSet claims = JwtClaimsSet.builder().subject("not-a-number")
                .issuedAt(clock.instant()).expiresAt(clock.instant().plusSeconds(3600)).build();
        String token = appEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims))
                .getTokenValue();

        me(token).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void aValidTokenForADeletedUserIs401() throws Exception {
        Session session = registerAndLogin();
        jdbc.sql("DELETE FROM users WHERE id = :id").param("id", session.id()).update();

        me(session.token()).andExpect(status().isUnauthorized());
    }

    @Test
    void garbageAndNonBearerCredentialsAre401() throws Exception {
        me("not.a.jwt").andExpect(status().isUnauthorized());
        me("garbage").andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz"))
                .andExpect(status().isUnauthorized());
        MvcResult empty = mvc.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, "Bearer ")).andReturn();
        assertThat(empty.getResponse().getStatus()).isEqualTo(401);
    }
}
