package com.sihe.emsbackend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A bounded, per-instance safety net for public authentication endpoints.
 * Production deployments should also rate-limit these routes at the edge so
 * limits are shared across instances and distributed attacks are absorbed
 * before they reach the application.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final int MAX_TRACKED_KEYS = 50_000;
    private static final Set<String> PROTECTED_PATHS = Set.of(
            "/api/login",
            "/api/login/verify-mfa",
            "/api/users/register",
            "/api/hosts/register",
            "/api/hosts/login",
            "/api/hosts/login/verify-mfa",
            "/api/admin/register",
            "/api/admin/login",
            "/api/admin/login/verify-mfa"
    );

    private final boolean enabled;
    private final int maxRequests;
    private final long windowMillis;
    private final Clock clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public AuthRateLimitFilter(boolean enabled, int maxRequests, long windowSeconds) {
        this(enabled, maxRequests, windowSeconds, Clock.systemUTC());
    }

    AuthRateLimitFilter(boolean enabled, int maxRequests, long windowSeconds, Clock clock) {
        if (maxRequests < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("Authentication rate-limit values must be positive");
        }
        this.enabled = enabled;
        this.maxRequests = maxRequests;
        this.windowMillis = Math.multiplyExact(windowSeconds, 1_000L);
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled
                || !"POST".equalsIgnoreCase(request.getMethod())
                || !PROTECTED_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        long now = clock.millis();
        pruneIfNeeded(now);

        String candidateKey = request.getRemoteAddr() + '|' + request.getRequestURI();
        String key = windows.size() >= MAX_TRACKED_KEYS && !windows.containsKey(candidateKey)
                ? "overflow|" + request.getRequestURI()
                : candidateKey;
        Decision decision = windows.compute(key, (ignored, current) -> {
            if (current == null || current.expiresAtMillis <= now) {
                Window fresh = new Window(1, now + windowMillis);
                return fresh;
            }
            current.count++;
            return current;
        }).decision(maxRequests, now);

        if (!decision.allowed()) {
            response.setStatus(429);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
            response.getWriter().write("{\"error\":\"too_many_authentication_requests\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void pruneIfNeeded(long now) {
        if (windows.size() < MAX_TRACKED_KEYS) {
            return;
        }
        windows.entrySet().removeIf(entry -> entry.getValue().expiresAtMillis <= now);
    }

    private static final class Window {
        private int count;
        private final long expiresAtMillis;

        private Window(int count, long expiresAtMillis) {
            this.count = count;
            this.expiresAtMillis = expiresAtMillis;
        }

        private Decision decision(int maximum, long now) {
            long retryAfter = Math.max(1, (expiresAtMillis - now + 999) / 1_000);
            return new Decision(count <= maximum, retryAfter);
        }
    }

    private record Decision(boolean allowed, long retryAfterSeconds) {}
}
