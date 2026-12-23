package com.shop.config.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.common.ClientIp;
import com.shop.common.ErrorResponse;
import com.shop.config.security.RateLimitService.Limit;
import com.shop.config.security.RateLimitService.ProbeResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/**
 * Global application-layer rate limiting filter for all /api/** endpoints
 * (complements Nginx edge rate limits and per-action auth/order limits).
 * Emits standard X-RateLimit-Limit, X-RateLimit-Remaining, and Retry-After headers.
 */
@Component
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimitService rateLimit;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        if (HttpMethod.OPTIONS.matches(req.getMethod())) return true;
        String uri = req.getRequestURI();
        if (uri == null || !uri.startsWith("/api/")) return true;
        // Telegram webhook is verified by secret header and must never be rate-limited
        if (uri.equals("/api/telegram/webhook")) return true;
        // Static logo and side poster endpoints are cached/fetched on page loads
        return uri.equals("/api/shop/logo") || uri.startsWith("/api/shop/side-banner/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String uri = req.getRequestURI();
        Limit limit = resolveLimit(uri);
        String ip = ClientIp.of(req);

        ProbeResult probe = rateLimit.tryConsume(limit, ip);
        res.setHeader("X-RateLimit-Limit", String.valueOf(limit.capacity()));
        res.setHeader("X-RateLimit-Remaining", String.valueOf(probe.remaining()));

        if (!probe.allowed()) {
            res.setHeader("Retry-After", String.valueOf(probe.retryAfterSeconds()));
            res.setStatus(429);
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(res.getOutputStream(), ErrorResponse.of(
                    429,
                    "RATE_LIMITED",
                    "Too many requests, please try again in " + probe.retryAfterSeconds() + " seconds",
                    uri,
                    Map.of("retryAfterSeconds", probe.retryAfterSeconds())));
            return;
        }
        chain.doFilter(req, res);
    }

    private static Limit resolveLimit(String uri) {
        if (uri.startsWith("/api/admin/uploads") || uri.contains("/khqr-image") || uri.contains("/shop-logo")
                || uri.contains("/side-banner/")) {
            return Limit.UPLOAD;
        }
        if (uri.startsWith("/api/admin/")) {
            return Limit.ADMIN_API;
        }
        return Limit.PUBLIC_API;
    }
}
