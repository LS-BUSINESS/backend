package com.shop.application.auth.service;

import com.shop.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Generates short-lived (5-minute) HMAC-SHA256 signed admin portal login tokens
 * so the static ADMIN_PORTAL_KEY is never exposed in URLs or cookies.
 *
 * Token format verified by Next.js middleware:
 *   <expiresEpochSec>.<nonceHex>.<base64url(HMAC-SHA256(portalKey, "portal:" + expires + ":" + nonce))>
 */
@Service
@RequiredArgsConstructor
public class AdminPortalTokenService {

    public static final Duration LINK_TTL = Duration.ofMinutes(5);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppProperties props;
    private final Clock clock;

    public Optional<String> issueLoginUrl() {
        String secret = props.getAdmin().getPortalKey();
        if (secret == null || secret.isBlank()) {
            return Optional.of(props.site() + "/admin/login");
        }
        String token = issueToken(secret.trim());
        return Optional.of(props.site() + "/admin/login?key=" + token);
    }

    public String issueToken(String secret) {
        long expires = clock.instant().plus(LINK_TTL).getEpochSecond();
        byte[] nonceBytes = new byte[16];
        RANDOM.nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);
        String payload = "portal:" + expires + ":" + nonce;
        String sig = hmacBase64Url(secret, payload);
        return expires + "." + nonce + "." + sig;
    }

    private static String hmacBase64Url(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
