package com.shop.application.auth.service;

import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.repository.AdminRepository;
import com.shop.application.auth.repository.LoginLogRepository;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.config.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServicePinLockoutTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T03:00:00Z"));
    private AdminRepository admins;
    private LoginLogRepository logs;
    private AuthService auth;
    private Admin admin;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        props.getJwt().setSecret("unit-test-secret-unit-test-secret-1234567890");
        JwtService jwt = new JwtService(props, new StandardEnvironment());
        Clock clock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        admin = new Admin();
        admin.setId(1L);
        admin.setEmail("owner@shop.test");
        admin.setPasswordHash(encoder.encode("Password123"));
        admin.setPinHash(encoder.encode("2468"));
        admin.setMustChangePassword(false);

        admins = mock(AdminRepository.class);
        logs = mock(LoginLogRepository.class);
        when(admins.findByEmailIgnoreCase("owner@shop.test")).thenReturn(Optional.of(admin));
        when(admins.findByIdForUpdate(1L)).thenReturn(Optional.of(admin));
        when(admins.findById(1L)).thenReturn(Optional.of(admin));
        when(admins.save(any())).thenAnswer(i -> i.getArgument(0));
        auth = new AuthService(admins, logs, encoder, jwt, props, clock);
    }

    private String pinToken() {
        return auth.login("owner@shop.test", "Password123", "1.2.3.4").pinToken();
    }

    @Test
    void correctPasswordAndPinIssueTokens() {
        var tokens = auth.verifyPin(pinToken(), "2468", "1.2.3.4");
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
        assertThat(admin.getFailedPinAttempts()).isZero();
    }

    @Test
    void wrongPasswordIsRejected() {
        assertThatThrownBy(() -> auth.login("owner@shop.test", "nope", "1.2.3.4"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void wrongPinReportsRemainingAttempts() {
        String token = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token, "0000", "1.2.3.4"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("INVALID_PIN");
                    assertThat(e.getDetails()).containsEntry("remainingAttempts", 4);
                });
        assertThat(admin.getFailedPinAttempts()).isEqualTo(1);
    }

    @Test
    void fiveWrongPinsLockTheAccountForFifteenMinutes() {
        String token = pinToken();
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> auth.verifyPin(token, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        }
        assertThatThrownBy(() -> auth.verifyPin(token, "0000", "ip"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("ACCOUNT_LOCKED");
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.LOCKED);
                });
        assertThat(admin.getLockedUntil()).isEqualTo(now.get().plus(Duration.ofMinutes(15)));

        // even the correct PIN is refused while locked
        assertThatThrownBy(() -> auth.verifyPin(token, "2468", "ip")).extracting("code").isEqualTo("ACCOUNT_LOCKED");
        // and so is a new password login
        assertThatThrownBy(() -> auth.login("owner@shop.test", "Password123", "ip"))
                .extracting("code").isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void lockExpiresAfterFifteenMinutes() {
        String token = pinToken();
        for (int i = 0; i < 5; i++) {
            try {
                auth.verifyPin(token, "0000", "ip");
            } catch (ApiException ignored) {
                // expected
            }
        }
        assertThat(admin.isLocked(now.get())).isTrue();
        now.set(now.get().plus(Duration.ofMinutes(15)).plusSeconds(1));
        // a new password login is allowed again, and the correct PIN works
        var tokens = auth.verifyPin(pinToken(), "2468", "ip");
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(admin.getLockedUntil()).isNull();
    }

    @Test
    void successfulPinResetsTheCounter() {
        String token = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token, "1111", "ip")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> auth.verifyPin(token, "1111", "ip")).isInstanceOf(ApiException.class);
        assertThat(admin.getFailedPinAttempts()).isEqualTo(2);
        auth.verifyPin(token, "2468", "ip");
        assertThat(admin.getFailedPinAttempts()).isZero();
    }

    @Test
    void pinPendingTokenCannotBeUsedAsAccessOrRefreshToken() {
        String token = pinToken();
        assertThatThrownBy(() -> auth.refresh(token)).extracting("code").isEqualTo("REFRESH_INVALID");
        assertThatThrownBy(() -> auth.verifyPin("garbage", "2468", "ip"))
                .extracting("code").isEqualTo("PIN_SESSION_EXPIRED");
    }

    @Test
    void logoutInvalidatesRefreshTokens() {
        var tokens = auth.verifyPin(pinToken(), "2468", "ip");
        assertThat(auth.refresh(tokens.refreshToken()).accessToken()).isNotBlank();
        auth.logout(1L);
        assertThatThrownBy(() -> auth.refresh(tokens.refreshToken())).extracting("code").isEqualTo("REFRESH_INVALID");
    }
}
