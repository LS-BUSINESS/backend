package com.shop.config.security;

import com.shop.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/**
 * Issues and verifies the three kinds of admin tokens:
 * <ul>
 *   <li>{@code pin_pending} – after a correct password, valid 5 minutes, only usable on /verify-pin</li>
 *   <li>{@code access} – 15 minutes, sent as Bearer token</li>
 *   <li>{@code refresh} – 7 days, carries the admin's token_version (logout invalidates it)</li>
 * </ul>
 */
@Slf4j
@Service
public class JwtService {

    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";
    public static final String TYPE_PIN_PENDING = "pin_pending";
    public static final String TYPE_OTP_PENDING = "otp_pending";
    public static final String TYPE_APPROVAL_PENDING = "approval_pending";

    private static final String ISSUER = "cosmetics-shop";

    private final SecretKey key;
    private final AppProperties.Jwt cfg;

    public JwtService(AppProperties props, Environment env) {
        this.cfg = props.getJwt();
        String secret = cfg.getSecret();
        if (secret == null || secret.isBlank()) {
            if (env.acceptsProfiles(Profiles.of("prod"))) {
                throw new IllegalStateException("JWT_SECRET must be set in production");
            }
            byte[] random = new byte[48];
            new SecureRandom().nextBytes(random);
            secret = java.util.Base64.getEncoder().encodeToString(random);
            log.warn("JWT_SECRET is not set: using a random secret (tokens become invalid on restart)");
        }
        this.key = Keys.hmacShaKeyFor(sha256(secret));
    }

    public record TokenClaims(long adminId, String email, String type, int tokenVersion,
                              boolean approved, String ip, Instant expiresAt) {
    }

    public String issue(long adminId, String email, String type, int tokenVersion) {
        return issue(adminId, email, type, tokenVersion, true, null);
    }

    public String issue(long adminId, String email, String type, int tokenVersion, boolean approved, String ip) {
        Duration ttl = switch (type) {
            case TYPE_ACCESS -> cfg.getAccessTtl();
            case TYPE_REFRESH -> cfg.getRefreshTtl();
            case TYPE_OTP_PENDING -> Duration.ofMinutes(15);
            case TYPE_APPROVAL_PENDING -> Duration.ofMinutes(6);
            case TYPE_PIN_PENDING -> cfg.getPinPendingTtl();
            default -> throw new IllegalArgumentException("Unknown token type " + type);
        };
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .issuer(ISSUER)
                .subject(Long.toString(adminId))
                .claim("email", email)
                .claim("typ", type)
                .claim("ver", tokenVersion)
                .claim("apr", approved)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)));
        if (ip != null && !ip.isBlank()) {
            builder.claim("ip", ip);
        }
        return builder.signWith(key).compact();
    }

    public Duration ttl(String type) {
        return switch (type) {
            case TYPE_ACCESS -> cfg.getAccessTtl();
            case TYPE_REFRESH -> cfg.getRefreshTtl();
            default -> cfg.getPinPendingTtl();
        };
    }

    /** Parses and verifies a token of the expected type; empty if invalid, expired or of another type. */
    public Optional<TokenClaims> verify(String token, String expectedType) {
        if (token == null || token.isBlank()) return Optional.empty();
        try {
            Claims c = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String type = c.get("typ", String.class);
            if (!expectedType.equals(type)) return Optional.empty();
            Integer ver = c.get("ver", Integer.class);
            Boolean apr = c.get("apr", Boolean.class);
            String ip = c.get("ip", String.class);
            return Optional.of(new TokenClaims(
                    Long.parseLong(c.getSubject()),
                    c.get("email", String.class),
                    type,
                    ver == null ? 0 : ver,
                    Boolean.TRUE.equals(apr),
                    ip,
                    c.getExpiration().toInstant()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
