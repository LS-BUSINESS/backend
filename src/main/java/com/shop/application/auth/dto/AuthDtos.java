package com.shop.application.auth.dto;

import com.shop.application.auth.entity.LoginLog;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 150) String email,
            @NotBlank @Size(max = 200) String password) {
    }

    /**
     * Result of a correct password:
     * - requiresOtp = true: 6-digit OTP sent to Telegram, verify via /verify-otp
     * - requiresPin = true: 4-digit PIN required via /verify-pin
     * - both false: tokens issued directly
     */
    public record PinChallenge(String pinToken, Instant expiresAt, int pinLength, boolean requiresPin,
                               boolean requiresOtp, TokenPair tokens) {
    }

    public record VerifyPinRequest(
            @NotBlank String pinToken,
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must be 4 digits") String pin) {
    }

    public record VerifyOtpRequest(
            @NotBlank String pinToken,
            @NotBlank @Pattern(regexp = "\\d{6}", message = "OTP must be 6 digits") String otp) {
    }

    public record ResendOtpRequest(@NotBlank String pinToken) {
    }

    /** Returned by /verify-otp: either requires final Telegram owner approval or contains final tokens. */
    public record OtpVerifyResult(boolean requiresApproval, String approvalToken, String requestId,
                                  Instant expiresAt, TokenPair tokens) {
    }

    public record ApprovalStatusRequest(@NotBlank String approvalToken, @NotBlank String requestId) {
    }

    public record ApprovalStatusResponse(String status, TokenPair tokens) {
    }

    public record CompleteSetupRequest(
            @NotBlank @Size(min = 8, max = 100, message = "Password must be 8-100 characters") String newPassword,
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must be 4 digits") String newPin) {
    }

    public record RefreshRequest(@NotBlank String refreshToken) {
    }

    public record AdminInfo(long id, String email, String name, boolean mustChangePassword, boolean hasPin) {
    }

    public record TokenPair(String accessToken, Instant accessExpiresAt,
                            String refreshToken, Instant refreshExpiresAt,
                            AdminInfo admin) {
    }

    public record SetPinRequest(
            @NotBlank String password,
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must be 4 digits") String newPin) {
    }

    public record ChangePinRequest(
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must be 4 digits") String currentPin,
            @NotBlank String password,
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must be 4 digits") String newPin) {
    }

    public record ChangePasswordRequest(
            @NotBlank String currentPassword,
            @NotBlank @Size(min = 8, max = 100, message = "Password must be 8-100 characters") String newPassword) {
    }

    public record LoginLogDto(long id, Long adminId, String email, String ip, String step, boolean success,
                              Instant createdAt) {
        public static LoginLogDto of(LoginLog l) {
            return new LoginLogDto(l.getId(), l.getAdminId(), l.getEmail(), l.getIp(), l.getStep().name(),
                    l.isSuccess(), l.getCreatedAt());
        }
    }
}
