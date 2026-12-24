package com.shop.application.auth.controller;

import com.shop.application.auth.dto.AuthDtos;
import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.service.AuthService;

import com.shop.application.auth.dto.AuthDtos.ApprovalStatusRequest;
import com.shop.application.auth.dto.AuthDtos.ApprovalStatusResponse;
import com.shop.application.auth.dto.AuthDtos.ChangePasswordRequest;
import com.shop.application.auth.dto.AuthDtos.ChangePinRequest;
import com.shop.application.auth.dto.AuthDtos.CompleteSetupRequest;
import com.shop.application.auth.dto.AuthDtos.LoginRequest;
import com.shop.application.auth.dto.AuthDtos.OtpVerifyResult;
import com.shop.application.auth.dto.AuthDtos.PinChallenge;
import com.shop.application.auth.dto.AuthDtos.RefreshRequest;
import com.shop.application.auth.dto.AuthDtos.ResendOtpRequest;
import com.shop.application.auth.dto.AuthDtos.SetPinRequest;
import com.shop.application.auth.dto.AuthDtos.TokenPair;
import com.shop.application.auth.dto.AuthDtos.VerifyOtpRequest;
import com.shop.application.auth.dto.AuthDtos.VerifyPinRequest;
import com.shop.common.ApiException;
import com.shop.common.ClientIp;
import com.shop.common.PageResponse;
import com.shop.config.AppProperties;
import com.shop.config.security.AdminPrincipal;
import com.shop.config.security.RateLimitService;
import com.shop.config.security.RateLimitService.Limit;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin auth")
@RestController
@RequestMapping("/api/admin/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String REFRESH_COOKIE = "adm_rt";

    private final AuthService authService;
    private final RateLimitService rateLimit;
    private final AppProperties props;

    @Operation(summary = "Step 1: email + password -> short-lived pin-pending token")
    @PostMapping("/login")
    public PinChallenge login(@Valid @RequestBody LoginRequest req, HttpServletRequest http, HttpServletResponse res) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.LOGIN, ip);
        PinChallenge challenge = authService.login(req.email(), req.password(), ip);
        if (challenge.tokens() != null) {
            setRefreshCookie(res, challenge.tokens(), http);
        }
        return challenge;
    }

    @Operation(summary = "Step 2: pin-pending token + 4-digit PIN -> Telegram OTP challenge (or tokens if Telegram disabled)")
    @PostMapping("/verify-pin")
    public PinChallenge verifyPin(@Valid @RequestBody VerifyPinRequest req, HttpServletRequest http, HttpServletResponse res) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.PIN, ip);
        PinChallenge challenge = authService.verifyPin(req.pinToken(), req.pin(), ip);
        if (challenge.tokens() != null) {
            setRefreshCookie(res, challenge.tokens(), http);
        }
        return challenge;
    }

    @Operation(summary = "Step 3: verify 6-digit Telegram OTP -> final Telegram owner approval (or tokens if Telegram disabled)")
    @PostMapping("/verify-otp")
    public OtpVerifyResult verifyOtp(@Valid @RequestBody VerifyOtpRequest req, HttpServletRequest http, HttpServletResponse res) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.PIN, ip);
        OtpVerifyResult result = authService.verifyOtpWithApproval(req.pinToken(), req.otp(), ip);
        if (result.tokens() != null) {
            setRefreshCookie(res, result.tokens(), http);
        }
        return result;
    }

    @Operation(summary = "Step 4: poll final Telegram owner approval status -> issues tokens once approved")
    @PostMapping("/approval-status")
    public ApprovalStatusResponse approvalStatus(@Valid @RequestBody ApprovalStatusRequest req,
                                                 HttpServletRequest http, HttpServletResponse res) {
        String ip = ClientIp.of(http);
        ApprovalStatusResponse result = authService.checkApprovalStatus(req.approvalToken(), req.requestId(), ip);
        if (result.tokens() != null) {
            setRefreshCookie(res, result.tokens(), http);
        }
        return result;
    }

    @Operation(summary = "Request a fresh 6-digit Telegram OTP after the current 5-minute OTP expires")
    @PostMapping("/resend-otp")
    public PinChallenge resendOtp(@Valid @RequestBody ResendOtpRequest req, HttpServletRequest http) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.PIN, ip);
        return authService.resendOtp(req.pinToken(), ip);
    }

    @Operation(summary = "Complete first-login setup: set new password and 4-digit PIN")
    @PostMapping("/complete-setup")
    public AuthDtos.AdminInfo completeSetup(@AuthenticationPrincipal AdminPrincipal admin,
                                            @Valid @RequestBody CompleteSetupRequest req) {
        return authService.completeSetup(admin.id(), req.newPassword(), req.newPin());
    }

    @PostMapping("/refresh")
    public TokenPair refresh(@CookieValue(name = REFRESH_COOKIE, required = false) String cookieToken,
                             @RequestBody(required = false) RefreshRequest req,
                             HttpServletRequest http, HttpServletResponse res) {
        rateLimit.check(Limit.REFRESH, ClientIp.of(http));
        String refreshToken = (cookieToken != null && !cookieToken.isBlank())
                ? cookieToken
                : (req != null ? req.refreshToken() : null);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in");
        }
        TokenPair tokens = authService.refresh(refreshToken, ClientIp.of(http));
        setRefreshCookie(res, tokens, http);
        return tokens;
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AdminPrincipal admin,
                                       HttpServletRequest http, HttpServletResponse res) {
        authService.logout(admin.id());
        clearRefreshCookie(res, http);
        return ResponseEntity.noContent().build();
    }

    private void setRefreshCookie(HttpServletResponse res, TokenPair tokens, HttpServletRequest http) {
        long maxAge = Math.max(0, Duration.between(Instant.now(), tokens.refreshExpiresAt()).getSeconds());
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, tokens.refreshToken())
                .httpOnly(true)
                .secure(isSecureRequest(http))
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse res, HttpServletRequest http) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true)
                .secure(isSecureRequest(http))
                .sameSite("Strict")
                .path("/")
                .maxAge(0)
                .build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private boolean isSecureRequest(HttpServletRequest http) {
        if (http.isSecure()) return true;
        String proto = http.getHeader("X-Forwarded-Proto");
        if (proto != null && proto.equalsIgnoreCase("https")) return true;
        return props.site().startsWith("https://");
    }

    @GetMapping("/me")
    public AuthDtos.AdminInfo me(@AuthenticationPrincipal AdminPrincipal admin) {
        return authService.me(admin.id());
    }

    @Operation(summary = "Set initial 4-digit PIN (after resetting temporary password)")
    @PostMapping("/pin")
    public ResponseEntity<Void> setInitialPin(@AuthenticationPrincipal AdminPrincipal admin,
                                              @Valid @RequestBody SetPinRequest req, HttpServletRequest http) {
        rateLimit.check(Limit.PIN, ClientIp.of(http));
        authService.setInitialPin(admin.id(), req.password(), req.newPin());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Change PIN (needs current PIN + password)")
    @PutMapping("/pin")
    public ResponseEntity<Void> changePin(@AuthenticationPrincipal AdminPrincipal admin,
                                          @Valid @RequestBody ChangePinRequest req, HttpServletRequest http) {
        rateLimit.check(Limit.PIN, ClientIp.of(http));
        authService.changePin(admin.id(), req.currentPin(), req.password(), req.newPin());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal AdminPrincipal admin,
                                               @Valid @RequestBody ChangePasswordRequest req, HttpServletRequest http) {
        rateLimit.check(Limit.LOGIN, ClientIp.of(http));
        authService.changePassword(admin.id(), req.currentPassword(), req.newPassword());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/login-logs")
    public PageResponse<AuthDtos.LoginLogDto> loginLogs(@RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return authService.loginLogs(page, size);
    }
}
