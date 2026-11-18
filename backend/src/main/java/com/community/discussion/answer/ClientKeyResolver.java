package com.community.discussion.answer;

import com.community.discussion.auth.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * The rate-limit key of a request: {@code user:<id>} when signed in, else {@code ip:<address>}.
 *
 * <p>Behind a reverse proxy (the nginx container) the socket address is the proxy's, so every visitor would share one
 * bucket. With {@code answer.trust-forwarded-for=true} the address comes from X-Forwarded-For instead, but ONLY when the
 * request itself arrives from one of {@code answer.trusted-proxies} (addresses or CIDR ranges). The header is read from
 * the right: trusted proxies are skipped and the first address that is not one of them is the client. Entries a client
 * put on the left of the header are therefore never believed, and a request that reaches the API directly (not through a
 * trusted proxy) cannot forge its address with the header at all.
 */
@Component
public class ClientKeyResolver {

    private final boolean trustForwardedFor;
    private final List<Cidr> trusted;

    public ClientKeyResolver(AnswerProperties properties) {
        this.trustForwardedFor = properties.trustForwardedFor();
        this.trusted = properties.trustedProxies().stream().filter(s -> !s.isBlank()).map(Cidr::parse).toList();
    }

    public String keyFor(HttpServletRequest request, Jwt jwt) {
        Long userId = CurrentUser.idOrNull(jwt);
        return userId != null ? "user:" + userId : "ip:" + clientAddress(request.getRemoteAddr(), request.getHeader("X-Forwarded-For"));
    }

    String clientAddress(String remoteAddr, String forwardedFor) {
        if (!trustForwardedFor || forwardedFor == null || forwardedFor.isBlank() || !isTrusted(remoteAddr)) {
            return remoteAddr;
        }
        String[] hops = forwardedFor.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = hops[i].strip();
            if (hop.isEmpty() || parse(hop) == null) {
                return remoteAddr; // a malformed header is not believed at all
            }
            if (!isTrusted(hop)) {
                return hop;
            }
        }
        return remoteAddr; // every hop was a trusted proxy
    }

    private boolean isTrusted(String address) {
        byte[] bytes = parse(address);
        return bytes != null && trusted.stream().anyMatch(c -> c.contains(bytes));
    }

    /** Literal IPs only (no DNS lookup, ever): null when the text is not an IPv4 or IPv6 literal. */
    private static byte[] parse(String text) {
        if (text == null || text.isEmpty() || !text.matches("[0-9a-fA-F:.]+")) {
            return null;
        }
        try {
            return InetAddress.getByName(text).getAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /** An address or a CIDR range, parsed at startup so a typo fails the boot instead of silently trusting nothing. */
    record Cidr(byte[] network, int prefixBits) {

        static Cidr parse(String text) {
            String[] parts = text.strip().split("/");
            byte[] address = ClientKeyResolver.parse(parts[0]);
            if (address == null || parts.length > 2) {
                throw new IllegalArgumentException("answer.trusted-proxies: not an IP address or CIDR range: " + text);
            }
            int bits = address.length * 8;
            if (parts.length == 2) {
                try {
                    bits = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("answer.trusted-proxies: bad prefix length: " + text, e);
                }
                if (bits < 0 || bits > address.length * 8) {
                    throw new IllegalArgumentException("answer.trusted-proxies: bad prefix length: " + text);
                }
            }
            return new Cidr(address, bits);
        }

        boolean contains(byte[] candidate) {
            if (candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefixBits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candidate[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefixBits % 8;
            if (rest == 0) {
                return true;
            }
            int mask = 0xFF << (8 - rest);
            return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
