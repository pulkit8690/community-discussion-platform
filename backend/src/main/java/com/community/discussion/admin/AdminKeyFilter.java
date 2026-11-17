package com.community.discussion.admin;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * Guards the operator endpoints with the {@code X-Admin-Key} header: {@code /api/admin/**} and {@code /actuator/metrics}.
 * A right key authenticates the request with the ADMIN authority (which the URL rules require); anything else never
 * reaches a controller. Not a Spring bean on purpose: the security chain builds it, so it is not also registered as a
 * plain servlet filter.
 *
 * <ul>
 *   <li>No key configured: {@code /api/admin/**} answers 404 (the endpoint does not exist, as far as anyone can tell);
 *       the metrics answer 401 like any private path.</li>
 *   <li>A missing or wrong key: 401. The comparison is constant-time and the key is never logged or echoed.</li>
 * </ul>
 */
public class AdminKeyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Admin-Key";

    private final AdminProperties properties;

    public AdminKeyFilter(AdminProperties properties) {
        this.properties = properties;
    }

    private static boolean isAdminPath(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/api/admin/") || path.equals("/actuator/metrics") || path.startsWith("/actuator/metrics/");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !isAdminPath(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!properties.enabled() && request.getRequestURI().startsWith(request.getContextPath() + "/api/admin/")) {
            problem(response, 404, "Not Found");
            return;
        }
        String provided = request.getHeader(HEADER);
        if (!properties.enabled() || provided == null || !constantTimeEquals(provided, properties.key())) {
            problem(response, 401, "Unauthorized");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "admin-key", null, List.of(new SimpleGrantedAuthority("ADMIN"))));
        chain.doFilter(request, response);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static void problem(HttpServletResponse response, int status, String title) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status + "}");
    }
}
