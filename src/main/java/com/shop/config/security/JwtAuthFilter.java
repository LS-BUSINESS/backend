package com.shop.config.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.application.auth.service.AdminSecurityGuardService;
import com.shop.common.ClientIp;
import com.shop.common.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates "Authorization: Bearer <access token>" requests as ROLE_ADMIN,
 * enforces the blocked-IP list and force-logout token versions, and alerts Telegram owners
 * if an unapproved or IP-mismatched (jailbreak / hijacked) admin session accesses /api/admin/**.
 */
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final AdminSecurityGuardService securityGuard;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = ClientIp.of(request);
        String uri = request.getRequestURI();

        // 1. Block banned IPs from all /api/admin/** endpoints immediately
        if (securityGuard.isIpBlocked(ip)) {
            writeError(response, 403, "IP_BLOCKED", "Access blocked by administrator", uri);
            return;
        }

        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            String raw = header.substring(7).trim();
            var opt = jwtService.verify(raw, JwtService.TYPE_ACCESS);
            if (opt.isPresent()) {
                var claims = opt.get();

                // 2. Immediately reject tokens revoked by Force Logout All
                if (!securityGuard.isTokenVersionValid(claims.adminId(), claims.tokenVersion())) {
                    writeError(response, 401, "SESSION_REVOKED", "Session was logged out by administrator", uri);
                    return;
                }

                // 3. Jailbreak check: token without admin Telegram approval
                if (!claims.approved()) {
                    securityGuard.reportUnapprovedAccess(
                            claims.email(), ip, uri, "Admin access attempted without Telegram approval");
                    writeError(response, 401, "APPROVAL_REQUIRED", "Admin approval required", uri);
                    return;
                }

                // 4. Suspicious IP check: approved token used from a different IP -> notify Telegram with 1-tap Force Logout & Block IP
                if (claims.ip() != null && !claims.ip().isBlank() && !claims.ip().equals(ip)) {
                    securityGuard.reportUnapprovedAccess(
                            claims.email(), ip, uri,
                            "Approved admin session accessed from new IP (login IP: " + claims.ip() + ")");
                }

                var principal = new AdminPrincipal(claims.adminId(), claims.email());
                var auth = new UsernamePasswordAuthenticationToken(principal, null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
        }
        chain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse res, int status, String code, String msg, String path) throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(res.getOutputStream(), ErrorResponse.of(status, code, msg, path, null));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/admin");
    }
}
