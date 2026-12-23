package com.shop.application.auth.service;

import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.repository.AdminRepository;
import com.shop.application.auth.repository.LoginLogRepository;
import com.shop.application.telegram.service.TelegramApi;
import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.config.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServicePinLockoutTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T03:00:00Z"));
    private AppProperties props;
    private JwtService jwt;
    private Clock clock;
    private AdminRepository admins;
    private LoginLogRepository logs;
    private AuthService auth;
    private Admin admin;

    @BeforeEach
    void setUp() {
        props = new AppProperties();
        props.getJwt().setSecret("unit-test-secret-unit-test-secret-1234567890");
        props.getTelegram().setOwnerChatIds("1075746232");
        jwt = new JwtService(props, new StandardEnvironment());
        clock = new Clock() {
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
    void correctPasswordAndPinIssueTokensWhenTelegramDisabled() {
        var res = auth.verifyPin(pinToken(), "2468", "1.2.3.4");
        assertThat(res.requiresOtp()).isFalse();
        assertThat(res.tokens()).isNotNull();
        assertThat(res.tokens().accessToken()).isNotBlank();
        assertThat(res.tokens().refreshToken()).isNotBlank();
        assertThat(admin.getFailedPinAttempts()).isZero();
    }

    @Test
    void threeStepLoginPasswordThenPinThenTelegramOtp() {
        TelegramApi telegram = mock(TelegramApi.class);
        when(telegram.hasToken()).thenReturn(true);
        when(telegram.sendMessage(anyLong(), anyString(), any())).thenReturn(Optional.of(999L));

        AuthService authWithTelegram = new AuthService(admins, logs, encoder, jwt, telegram, props, clock);

        // Step 1: Password -> PIN challenge
        var step1 = authWithTelegram.login("owner@shop.test", "Password123", "1.2.3.4");
        assertThat(step1.requiresPin()).isTrue();
        assertThat(step1.requiresOtp()).isFalse();

        // Step 2: PIN -> OTP challenge sent to TELEGRAM_OWNER_CHAT_IDS
        var step2 = authWithTelegram.verifyPin(step1.pinToken(), "2468", "1.2.3.4");
        assertThat(step2.requiresOtp()).isTrue();
        assertThat(step2.tokens()).isNull();

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        verify(telegram).sendMessage(org.mockito.ArgumentMatchers.eq(1075746232L), textCaptor.capture(), any());
        Matcher m = Pattern.compile("<code>(\\d{6})</code>").matcher(textCaptor.getValue());
        assertThat(m.find()).isTrue();
        String otp = m.group(1);

        // Step 3: OTP -> access + refresh tokens
        var tokens = authWithTelegram.verifyOtp(step2.pinToken(), otp, "1.2.3.4");
        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(tokens.refreshToken()).isNotBlank();
    }

    @Test
    void otpCannotBeResentWhileValidWithin5MinutesAndCanBeResentAfterExpiry() {
        TelegramApi telegram = mock(TelegramApi.class);
        when(telegram.hasToken()).thenReturn(true);
        when(telegram.sendMessage(anyLong(), anyString(), any())).thenReturn(Optional.of(999L));

        AuthService authWithTelegram = new AuthService(admins, logs, encoder, jwt, telegram, props, clock);

        var step1 = authWithTelegram.login("owner@shop.test", "Password123", "1.2.3.4");
        var step2 = authWithTelegram.verifyPin(step1.pinToken(), "2468", "1.2.3.4");
        assertThat(step2.expiresAt()).isEqualTo(now.get().plus(Duration.ofMinutes(5)));

        // Within 5 minutes: resendOtp is rejected with OTP_STILL_VALID (429)
        now.set(now.get().plus(Duration.ofMinutes(2)));
        assertThatThrownBy(() -> authWithTelegram.resendOtp(step2.pinToken(), "1.2.3.4"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("OTP_STILL_VALID");
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                });

        // After 5 minutes: old OTP is rejected as OTP_EXPIRED, and resendOtp issues a fresh OTP
        now.set(now.get().plus(Duration.ofMinutes(3)).plusSeconds(1));
        assertThatThrownBy(() -> authWithTelegram.verifyOtp(step2.pinToken(), "000000", "1.2.3.4"))
                .extracting("code").isEqualTo("OTP_EXPIRED");

        var resent = authWithTelegram.resendOtp(step2.pinToken(), "1.2.3.4");
        assertThat(resent.requiresOtp()).isTrue();
        assertThat(resent.expiresAt()).isEqualTo(now.get().plus(Duration.ofMinutes(5)));

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        verify(telegram, org.mockito.Mockito.times(2))
                .sendMessage(org.mockito.ArgumentMatchers.eq(1075746232L), textCaptor.capture(), any());
        Matcher m = Pattern.compile("<code>(\\d{6})</code>").matcher(textCaptor.getAllValues().get(1));
        assertThat(m.find()).isTrue();

        var tokens = authWithTelegram.verifyOtp(resent.pinToken(), m.group(1), "1.2.3.4");
        assertThat(tokens.accessToken()).isNotBlank();
    }

    @Test
    void wrongPasswordIsRejected() {
        assertThatThrownBy(() -> auth.login("owner@shop.test", "nope", "1.2.3.4"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void wrongPinDoesNotExposeRemainingAttemptsOrLockDetails() {
        String token = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token, "0000", "1.2.3.4"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("INVALID_PIN");
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.getDetails()).isEmpty();
                });
        assertThat(admin.getFailedPinAttempts()).isEqualTo(1);
    }

    @Test
    void progressiveSilentLockoutPolicy3m5m15m30mThenDoubles() {
        assertThat(AuthService.pinLockMinutesForAttempts(1)).isZero();
        assertThat(AuthService.pinLockMinutesForAttempts(2)).isZero();
        assertThat(AuthService.pinLockMinutesForAttempts(3)).isEqualTo(3);
        assertThat(AuthService.pinLockMinutesForAttempts(4)).isEqualTo(5);
        assertThat(AuthService.pinLockMinutesForAttempts(5)).isEqualTo(15);
        assertThat(AuthService.pinLockMinutesForAttempts(6)).isEqualTo(30);
        assertThat(AuthService.pinLockMinutesForAttempts(7)).isEqualTo(60);
        assertThat(AuthService.pinLockMinutesForAttempts(8)).isEqualTo(120);

        // Attempts 1 & 2: no lock
        String token = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        assertThat(admin.getLockedUntil()).isNull();
        assertThatThrownBy(() -> auth.verifyPin(token, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        assertThat(admin.getLockedUntil()).isNull();

        // Attempt 3: silent 3-minute lock (still returns generic INVALID_PIN, never reveals lock)
        assertThatThrownBy(() -> auth.verifyPin(token, "0000", "ip"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("INVALID_PIN");
                    assertThat(e.getDetails()).isEmpty();
                });
        assertThat(admin.getLockedUntil()).isEqualTo(now.get().plus(Duration.ofMinutes(3)));

        // Even correct PIN is silently rejected while locked
        assertThatThrownBy(() -> auth.verifyPin(token, "2468", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        // And login is silently rejected as INVALID_CREDENTIALS
        assertThatThrownBy(() -> auth.login("owner@shop.test", "Password123", "ip"))
                .extracting("code").isEqualTo("INVALID_CREDENTIALS");

        // After 3m expires, attempt 4 wrong -> 5-minute lock
        now.set(now.get().plus(Duration.ofMinutes(3)).plusSeconds(1));
        String token4 = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token4, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        assertThat(admin.getLockedUntil()).isEqualTo(now.get().plus(Duration.ofMinutes(5)));

        // After 5m expires, attempt 5 wrong -> 15-minute lock
        now.set(now.get().plus(Duration.ofMinutes(5)).plusSeconds(1));
        String token5 = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token5, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        assertThat(admin.getLockedUntil()).isEqualTo(now.get().plus(Duration.ofMinutes(15)));

        // After 15m expires, attempt 6 wrong -> 30-minute lock
        now.set(now.get().plus(Duration.ofMinutes(15)).plusSeconds(1));
        String token6 = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token6, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        assertThat(admin.getLockedUntil()).isEqualTo(now.get().plus(Duration.ofMinutes(30)));

        // After 30m expires, attempt 7 wrong -> 60-minute lock (x2)
        now.set(now.get().plus(Duration.ofMinutes(30)).plusSeconds(1));
        String token7 = pinToken();
        assertThatThrownBy(() -> auth.verifyPin(token7, "0000", "ip")).extracting("code").isEqualTo("INVALID_PIN");
        assertThat(admin.getLockedUntil()).isEqualTo(now.get().plus(Duration.ofMinutes(60)));

        // After 60m expires, correct PIN succeeds and resets attempts & lock
        now.set(now.get().plus(Duration.ofMinutes(60)).plusSeconds(1));
        var ok = auth.verifyPin(pinToken(), "2468", "ip");
        assertThat(ok.tokens().accessToken()).isNotBlank();
        assertThat(admin.getFailedPinAttempts()).isZero();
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
}
