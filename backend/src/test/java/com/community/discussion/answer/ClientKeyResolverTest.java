package com.community.discussion.answer;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The rate-limit key, in both modes of answer.trust-forwarded-for. */
class ClientKeyResolverTest {

    private static AnswerProperties props(boolean trust, String... proxies) {
        return new AnswerProperties(true, 6, 1200, Duration.ofMinutes(10), Duration.ofSeconds(8), trust, List.of(proxies),
                new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm("", "https://example.invalid", "", ""));
    }

    private static MockHttpServletRequest request(String remote, String forwardedFor) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr(remote);
        if (forwardedFor != null) {
            r.addHeader("X-Forwarded-For", forwardedFor);
        }
        return r;
    }

    private static Jwt jwtFor(String subject) {
        return Jwt.withTokenValue("t").header("alg", "none").subject(subject).issuedAt(Instant.EPOCH).expiresAt(Instant.EPOCH.plusSeconds(60)).build();
    }

    // ---- default mode: the header is ignored ------------------------------------------------------------------

    @Test
    void byDefaultTheSocketAddressIsUsedAndTheHeaderIsIgnored() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(false));
        assertThat(resolver.keyFor(request("172.18.0.5", "203.0.113.9"), null)).isEqualTo("ip:172.18.0.5");
        assertThat(resolver.keyFor(request("172.18.0.5", null), null)).isEqualTo("ip:172.18.0.5");
    }

    @Test
    void evenFromAListedProxyTheHeaderIsIgnoredWhileTrustIsOff() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(false, "172.18.0.5"));
        assertThat(resolver.keyFor(request("172.18.0.5", "203.0.113.9"), null)).isEqualTo("ip:172.18.0.5");
    }

    // ---- trust mode ----------------------------------------------------------------------------------------------

    @Test
    void behindATrustedProxyTheClientAddressComesFromTheHeader() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "172.18.0.5"));
        assertThat(resolver.keyFor(request("172.18.0.5", "203.0.113.9"), null)).isEqualTo("ip:203.0.113.9");
    }

    @Test
    void aRequestThatDoesNotComeFromATrustedProxyCannotForgeItsAddress() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "172.18.0.5"));
        assertThat(resolver.keyFor(request("198.51.100.7", "203.0.113.9"), null)).isEqualTo("ip:198.51.100.7");
    }

    @Test
    void entriesTheClientPutOnTheLeftOfTheHeaderAreNeverBelieved() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "172.18.0.5"));
        // the client sent "1.2.3.4"; the proxy appended the real peer
        assertThat(resolver.keyFor(request("172.18.0.5", "1.2.3.4, 203.0.113.9"), null)).isEqualTo("ip:203.0.113.9");
    }

    @Test
    void aChainOfTrustedProxiesIsWalkedFromTheRight() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "172.18.0.0/16", "10.0.0.7"));
        assertThat(resolver.keyFor(request("172.18.0.5", "1.2.3.4, 203.0.113.9, 10.0.0.7, 172.18.0.9"), null)).isEqualTo("ip:203.0.113.9");
    }

    @Test
    void cidrRangesIncludingNonByteAlignedOnesAndIpv6() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "10.1.0.0/12", "fd00::/8"));
        assertThat(resolver.keyFor(request("10.15.255.1", "203.0.113.9"), null)).isEqualTo("ip:203.0.113.9"); // inside /12
        assertThat(resolver.keyFor(request("10.16.0.1", "203.0.113.9"), null)).isEqualTo("ip:10.16.0.1");    // just outside
        assertThat(resolver.keyFor(request("fd12::1", "2001:db8::5"), null)).isEqualTo("ip:2001:db8::5");
    }

    @Test
    void aMalformedHeaderOrOneWithOnlyTrustedHopsFallsBackToTheSocket() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "172.18.0.5"));
        assertThat(resolver.keyFor(request("172.18.0.5", "not-an-ip"), null)).isEqualTo("ip:172.18.0.5");
        assertThat(resolver.keyFor(request("172.18.0.5", "203.0.113.9, evil.example.com"), null)).isEqualTo("ip:172.18.0.5");
        assertThat(resolver.keyFor(request("172.18.0.5", "172.18.0.5"), null)).isEqualTo("ip:172.18.0.5");
        assertThat(resolver.keyFor(request("172.18.0.5", " "), null)).isEqualTo("ip:172.18.0.5");
    }

    // ---- the key of a signed-in user, and configuration errors --------------------------------------------------

    @Test
    void aSignedInUserIsKeyedByIdWhateverTheAddress() {
        ClientKeyResolver resolver = new ClientKeyResolver(props(true, "172.18.0.5"));
        assertThat(resolver.keyFor(request("172.18.0.5", "203.0.113.9"), jwtFor("42"))).isEqualTo("user:42");
    }

    @Test
    void trustWithoutProxiesIsAStartupError() {
        assertThatThrownBy(() -> props(true)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trusted-proxies");
        assertThatThrownBy(() -> props(true, " ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBadProxyEntryFailsTheStartupInsteadOfTrustingNothingSilently() {
        assertThatThrownBy(() -> new ClientKeyResolver(props(true, "nginx"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClientKeyResolver(props(true, "10.0.0.0/33"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClientKeyResolver(props(true, "10.0.0.0/x"))).isInstanceOf(IllegalArgumentException.class);
    }
}
