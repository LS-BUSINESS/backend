package com.shop.application.auth.controller;

import com.shop.application.auth.dto.AuthDtos;
import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.service.AuthService;

import com.shop.application.auth.dto.AuthDtos.ChangePasswordRequest;
import com.shop.application.auth.dto.AuthDtos.ChangePinRequest;
import com.shop.application.auth.dto.AuthDtos.CompleteSetupRequest;
import com.shop.application.auth.dto.AuthDtos.LoginRequest;
import com.shop.application.auth.dto.AuthDtos.PinChallenge;
import com.shop.application.auth.dto.AuthDtos.RefreshRequest;
import com.shop.application.auth.dto.AuthDtos.SetPinRequest;
import com.shop.application.auth.dto.AuthDtos.TokenPair;
import com.shop.application.auth.dto.AuthDtos.VerifyOtpRequest;
import com.shop.application.auth.dto.AuthDtos.VerifyPinRequest;
import com.shop.common.ClientIp;
import com.shop.common.PageResponse;
import com.shop.config.security.AdminPrincipal;
import com.shop.config.security.RateLimitService;
import com.shop.config.security.RateLimitService.Limit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

    private final AuthService authService;
    private final RateLimitService rateLimit;

    @Operation(summary = "Step 1: email + password -> short-lived pin-pending token")
    @PostMapping("/login")
    public PinChallenge login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.LOGIN, ip);
        return authService.login(req.email(), req.password(), ip);
    }

    @Operation(summary = "Step 2: pin-pending token + 4-digit PIN -> access + refresh tokens")
    @PostMapping("/verify-pin")
    public TokenPair verifyPin(@Valid @RequestBody VerifyPinRequest req, HttpServletRequest http) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.PIN, ip);
        return authService.verifyPin(req.pinToken(), req.pin(), ip);
    }

    @Operation(summary = "Step 2 (first login): verify 6-digit Telegram OTP -> access + refresh tokens")
    @PostMapping("/verify-otp")
    public TokenPair verifyOtp(@Valid @RequestBody VerifyOtpRequest req, HttpServletRequest http) {
        String ip = ClientIp.of(http);
        rateLimit.check(Limit.PIN, ip);
        return authService.verifyOtp(req.pinToken(), req.otp(), ip);
    }

    @Operation(summary = "Complete first-login setup: set new password and 4-digit PIN")
    @PostMapping("/complete-setup")
    public AuthDtos.AdminInfo completeSetup(@AuthenticationPrincipal AdminPrincipal admin,
                                            @Valid @RequestBody CompleteSetupRequest req) {
        return authService.completeSetup(admin.id(), req.newPassword(), req.newPin());
    }

    @PostMapping("/refresh")
    public TokenPair refresh(@Valid @RequestBody RefreshRequest req, HttpServletRequest http) {
        rateLimit.check(Limit.REFRESH, ClientIp.of(http));
        return authService.refresh(req.refreshToken());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AdminPrincipal admin) {
        authService.logout(admin.id());
        return ResponseEntity.noContent().build();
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
