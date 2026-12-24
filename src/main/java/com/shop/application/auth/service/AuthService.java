package com.shop.application.auth.service;

import com.shop.application.auth.dto.AuthDtos;
import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.entity.LoginLog;
import com.shop.application.auth.repository.AdminRepository;
import com.shop.application.auth.repository.LoginLogRepository;

import com.shop.application.auth.dto.AuthDtos.AdminInfo;
import com.shop.application.auth.dto.AuthDtos.ApprovalStatusResponse;
import com.shop.application.auth.dto.AuthDtos.OtpVerifyResult;
import com.shop.application.auth.dto.AuthDtos.PinChallenge;
import com.shop.application.auth.dto.AuthDtos.TokenPair;
import com.shop.application.telegram.service.TelegramApi;
import com.shop.common.ApiException;
import com.shop.common.PageResponse;
import com.shop.config.AppProperties;
import com.shop.config.security.JwtService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Three-step admin login:
 * - First login (temp password): password -> 6-digit Telegram OTP -> access + refresh tokens -> set new password & PIN.
 * - Normal login: password -> 4-digit PIN -> 6-digit Telegram OTP (sent to TELEGRAM_OWNER_CHAT_IDS) -> access + refresh tokens.
 *
 * Progressive silent PIN lockout (cached in memory + persisted on Admin, never revealed to frontend):
 * 3 fails = 3 min, 4 fails = 5 min, 5 fails = 15 min, 6 fails = 30 min, 7+ fails = x2 each time (60, 120, ...).
 */
@Slf4j
@Service
public class AuthService {

    private static final SecureRandom OTP_RANDOM = new SecureRandom();
    private static final Duration OTP_TTL = Duration.ofMinutes(5);
    private static final long MAX_LOCK_MINUTES = 24L * 60L;

    private record PinLockState(int attempts, Instant lockedUntil) {
    }

    private final ConcurrentHashMap<Long, PinLockState> pinLockCache = new ConcurrentHashMap<>();

    private final AdminRepository adminRepository;
    private final LoginLogRepository loginLogRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TelegramApi telegramApi;
    private final AdminSecurityGuardService securityGuard;
    private final AppProperties props;
    private final Clock clock;

    @Autowired
    public AuthService(AdminRepository adminRepository, LoginLogRepository loginLogRepository,
                       PasswordEncoder passwordEncoder, JwtService jwtService, TelegramApi telegramApi,
                       AdminSecurityGuardService securityGuard, AppProperties props, Clock clock) {
        this.adminRepository = adminRepository;
        this.loginLogRepository = loginLogRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.telegramApi = telegramApi;
        this.securityGuard = securityGuard;
        this.props = props;
        this.clock = clock;
    }

    /** Backwards-compatible constructor for unit tests without SecurityGuard. */
    AuthService(AdminRepository adminRepository, LoginLogRepository loginLogRepository,
                PasswordEncoder passwordEncoder, JwtService jwtService, TelegramApi telegramApi,
                AppProperties props, Clock clock) {
        this(adminRepository, loginLogRepository, passwordEncoder, jwtService, telegramApi, null, props, clock);
    }

    /** Backwards-compatible constructor for unit tests without TelegramApi / SecurityGuard. */
    AuthService(AdminRepository adminRepository, LoginLogRepository loginLogRepository,
                PasswordEncoder passwordEncoder, JwtService jwtService, AppProperties props, Clock clock) {
        this(adminRepository, loginLogRepository, passwordEncoder, jwtService, null, null, props, clock);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public PinChallenge login(String email, String password, String ip) {
        Instant now = clock.instant();
        String normalized = email.trim().toLowerCase();
        Admin admin = adminRepository.findByEmailIgnoreCase(normalized).orElse(null);
        if (admin == null || !passwordEncoder.matches(password, admin.getPasswordHash())) {
            loginLogRepository.save(LoginLog.of(admin == null ? null : admin.getId(), normalized, ip,
                    LoginLog.Step.PASSWORD, false, now));
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        if (isSilentlyLocked(admin, now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), normalized, ip, LoginLog.Step.PASSWORD, false, now));
            throw ApiException.unauthorized("INVALID_CREDENTIALS", "Invalid email or password");
        }
        loginLogRepository.save(LoginLog.of(admin.getId(), normalized, ip, LoginLog.Step.PASSWORD, true, now));
        if (admin.isMustChangePassword()) {
            return issueOtpChallenge(admin, now, "Admin First-Login OTP");
        }
        if (!admin.hasPin()) {
            return new PinChallenge(null, null, 0, false, false, issueTokens(admin, now));
        }
        String token = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_PIN_PENDING,
                admin.getTokenVersion());
        return new PinChallenge(token, now.plus(jwtService.ttl(JwtService.TYPE_PIN_PENDING)), 4, true, false, null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public PinChallenge verifyPin(String pinToken, String pin, String ip) {
        Instant now = clock.instant();
        var claims = jwtService.verify(pinToken, JwtService.TYPE_PIN_PENDING)
                .orElseThrow(() -> ApiException.unauthorized("PIN_SESSION_EXPIRED",
                        "Your login session expired, please sign in again"));
        Admin admin = adminRepository.findByIdForUpdate(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("PIN_SESSION_EXPIRED", "Please sign in again"));
        if (!admin.hasPin()) {
            throw ApiException.badRequest("PIN_NOT_SET", "PIN is not set yet");
        }

        // Silent lockout check (cache + DB): do not reveal lock status or timer to the frontend.
        if (isSilentlyLocked(admin, now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            throw ApiException.unauthorized("INVALID_PIN", "Wrong PIN");
        }

        if (!passwordEncoder.matches(pin, admin.getPinHash())) {
            int attempts = effectiveAttempts(admin) + 1;
            long lockMins = pinLockMinutesForAttempts(attempts);
            Instant lockedUntil = lockMins > 0 ? now.plus(Duration.ofMinutes(lockMins)) : null;
            admin.setFailedPinAttempts(attempts);
            admin.setLockedUntil(lockedUntil);
            adminRepository.save(admin);
            pinLockCache.put(admin.getId(), new PinLockState(attempts, lockedUntil));
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            if (lockMins > 0) {
                log.warn("Admin {} silently locked for {} min after {} wrong PIN attempts (until {}, ip {})",
                        admin.getEmail(), lockMins, attempts, lockedUntil, ip);
            }
            // Do not expose remaining attempts or lock duration on frontend
            throw ApiException.unauthorized("INVALID_PIN", "Wrong PIN");
        }

        clearPinLock(admin);
        adminRepository.save(admin);
        loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, true, now));

        if (telegramApi != null) {
            return issueOtpChallenge(admin, now, "Admin Login OTP");
        }
        return new PinChallenge(null, null, 0, false, false, issueTokens(admin, now));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair verifyOtp(String otpToken, String otp, String ip) {
        Admin admin = verifyOtpInternal(otpToken, otp, ip);
        return issueTokens(admin, clock.instant(), true, ip);
    }

    /**
     * Step 3 -> Step 4: verifies the 6-digit Telegram OTP. When Telegram owner approval is configured,
     * sends a final Approve / Deny & Block IP request to Telegram and waits for owner confirmation.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public OtpVerifyResult verifyOtpWithApproval(String otpToken, String otp, String ip) {
        Admin admin = verifyOtpInternal(otpToken, otp, ip);
        Instant now = clock.instant();
        if (securityGuard != null && securityGuard.isTelegramApprovalAvailable()) {
            var req = securityGuard.createApprovalRequest(admin, ip);
            String approvalToken = jwtService.issue(admin.getId(), admin.getEmail(),
                    JwtService.TYPE_APPROVAL_PENDING, admin.getTokenVersion(), false, ip);
            return new OtpVerifyResult(true, approvalToken, req.requestId(), req.expiresAt(), null);
        }
        return new OtpVerifyResult(false, null, null, null, issueTokens(admin, now, true, ip));
    }

    @Transactional(readOnly = true)
    public ApprovalStatusResponse checkApprovalStatus(String approvalToken, String requestId, String ip) {
        var claims = jwtService.verify(approvalToken, JwtService.TYPE_APPROVAL_PENDING)
                .orElseThrow(() -> ApiException.unauthorized("APPROVAL_EXPIRED",
                        "Approval session expired, please sign in again"));
        if (securityGuard == null) {
            throw ApiException.unauthorized("APPROVAL_EXPIRED", "Approval session expired");
        }
        var status = securityGuard.checkAndConsume(requestId, claims.adminId(), ip);
        if (status != AdminSecurityGuardService.ApprovalStatus.APPROVED) {
            return new ApprovalStatusResponse(status.name(), null);
        }
        Admin admin = adminRepository.findById(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("APPROVAL_EXPIRED", "Account not found"));
        if (admin.getTokenVersion() != claims.tokenVersion()) {
            return new ApprovalStatusResponse(AdminSecurityGuardService.ApprovalStatus.EXPIRED.name(), null);
        }
        return new ApprovalStatusResponse(status.name(), issueTokens(admin, clock.instant(), true, ip));
    }

    private Admin verifyOtpInternal(String otpToken, String otp, String ip) {
        Instant now = clock.instant();
        var claims = jwtService.verify(otpToken, JwtService.TYPE_OTP_PENDING)
                .orElseThrow(() -> ApiException.unauthorized("OTP_SESSION_EXPIRED",
                        "Your verification session expired, please sign in again"));
        Admin admin = adminRepository.findByIdForUpdate(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("OTP_SESSION_EXPIRED", "Please sign in again"));

        if (isSilentlyLocked(admin, now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            throw ApiException.unauthorized("INVALID_OTP", "Wrong OTP code");
        }
        if (admin.getOtpHash() == null || admin.getOtpExpiresAt() == null || !admin.getOtpExpiresAt().isAfter(now)) {
            throw ApiException.unauthorized("OTP_EXPIRED", "OTP expired, please sign in again");
        }
        if (!passwordEncoder.matches(otp, admin.getOtpHash())) {
            int attempts = effectiveAttempts(admin) + 1;
            long lockMins = pinLockMinutesForAttempts(attempts);
            Instant lockedUntil = lockMins > 0 ? now.plus(Duration.ofMinutes(lockMins)) : null;
            admin.setFailedPinAttempts(attempts);
            admin.setLockedUntil(lockedUntil);
            if (lockMins > 0) {
                admin.setOtpHash(null);
                admin.setOtpExpiresAt(null);
                log.warn("Admin {} silently locked for {} min after {} wrong OTP attempts (until {}, ip {})",
                        admin.getEmail(), lockMins, attempts, lockedUntil, ip);
            }
            adminRepository.save(admin);
            pinLockCache.put(admin.getId(), new PinLockState(attempts, lockedUntil));
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            throw ApiException.unauthorized("INVALID_OTP", "Wrong OTP code");
        }

        clearPinLock(admin);
        admin.setOtpHash(null);
        admin.setOtpExpiresAt(null);
        adminRepository.save(admin);
        loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, true, now));
        return admin;
    }

    /** Progressive lockout schedule: 3 -> 3m, 4 -> 5m, 5 -> 15m, 6 -> 30m, 7+ -> x2 each (capped at 24h). */
    static long pinLockMinutesForAttempts(int attempts) {
        if (attempts < 3) return 0;
        return switch (attempts) {
            case 3 -> 3;
            case 4 -> 5;
            case 5 -> 15;
            case 6 -> 30;
            default -> Math.min(MAX_LOCK_MINUTES, 30L << Math.min(attempts - 6, 10));
        };
    }

    private int effectiveAttempts(Admin admin) {
        PinLockState cached = pinLockCache.get(admin.getId());
        return cached == null ? admin.getFailedPinAttempts() : Math.max(admin.getFailedPinAttempts(), cached.attempts());
    }

    private boolean isSilentlyLocked(Admin admin, Instant now) {
        if (admin.isLocked(now)) return true;
        PinLockState cached = pinLockCache.get(admin.getId());
        return cached != null && cached.lockedUntil() != null && cached.lockedUntil().isAfter(now);
    }

    private void clearPinLock(Admin admin) {
        admin.setFailedPinAttempts(0);
        admin.setLockedUntil(null);
        pinLockCache.remove(admin.getId());
    }

    /**
     * Requests a fresh 6-digit Telegram OTP ONLY after the previous 5-minute OTP has expired.
     * While the current OTP is still valid, rejects the request so valid codes are never overwritten or spammed.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public PinChallenge resendOtp(String otpToken, String ip) {
        Instant now = clock.instant();
        var claims = jwtService.verify(otpToken, JwtService.TYPE_OTP_PENDING)
                .orElseThrow(() -> ApiException.unauthorized("OTP_SESSION_EXPIRED",
                        "Your verification session expired, please sign in again"));
        Admin admin = adminRepository.findByIdForUpdate(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("OTP_SESSION_EXPIRED", "Please sign in again"));

        if (isSilentlyLocked(admin, now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            throw ApiException.unauthorized("OTP_SESSION_EXPIRED", "Your verification session expired, please sign in again");
        }

        if (admin.getOtpHash() != null && admin.getOtpExpiresAt() != null && admin.getOtpExpiresAt().isAfter(now)) {
            long remainingSeconds = Math.max(1, Duration.between(now, admin.getOtpExpiresAt()).getSeconds());
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_STILL_VALID",
                    "Current OTP is still valid. Please wait until it expires before requesting a new one.",
                    Map.of("retryAfterSeconds", remainingSeconds, "expiresAt", admin.getOtpExpiresAt().toString()));
        }

        String title = admin.isMustChangePassword() ? "Admin First-Login OTP" : "Admin Login OTP";
        return issueOtpChallenge(admin, now, title);
    }

    private PinChallenge issueOtpChallenge(Admin admin, Instant now, String title) {
        Instant expiresAt;
        // Reuse existing unexpired 5-minute OTP instead of overwriting or spamming Telegram
        if (admin.getOtpHash() != null && admin.getOtpExpiresAt() != null && admin.getOtpExpiresAt().isAfter(now)) {
            expiresAt = admin.getOtpExpiresAt();
        } else {
            String otp = String.format("%06d", OTP_RANDOM.nextInt(1_000_000));
            expiresAt = now.plus(OTP_TTL);
            admin.setOtpHash(passwordEncoder.encode(otp));
            admin.setOtpExpiresAt(expiresAt);
            adminRepository.save(admin);
            sendOtpToTelegram(admin.getEmail(), otp, title);
        }
        String token = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_OTP_PENDING,
                admin.getTokenVersion());
        return new PinChallenge(token, expiresAt, 6, false, true, null);
    }

    @Transactional
    public AdminInfo completeSetup(long adminId, String newPassword, String newPin) {
        Admin admin = adminRepository.findByIdForUpdate(adminId).orElseThrow(() -> ApiException.notFound("Admin"));
        if (!admin.isMustChangePassword() && admin.hasPin()) {
            throw ApiException.badRequest("SETUP_ALREADY_DONE", "Initial setup is already completed");
        }
        admin.setPasswordHash(passwordEncoder.encode(newPassword));
        admin.setMustChangePassword(false);
        admin.setPinHash(passwordEncoder.encode(newPin));
        adminRepository.save(admin);
        return new AdminInfo(admin.getId(), admin.getEmail(), admin.getName(), false, true);
    }

    private void sendOtpToTelegram(String email, String otp, String title) {
        if (telegramApi == null || !telegramApi.hasToken()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TELEGRAM_NOT_CONFIGURED",
                    "Telegram bot is not configured to deliver OTP");
        }
        var owners = props.getTelegram().ownerIds();
        if (owners.isEmpty()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TELEGRAM_OWNERS_EMPTY",
                    "TELEGRAM_OWNER_CHAT_IDS is empty; cannot send OTP");
        }
        String text = "🔐 <b>" + title + "</b>\n\nAccount: <code>" + email + "</code>\n"
                + "Code: <code>" + otp + "</code>\n\nExpires in 5 minutes.";
        int sent = 0;
        for (Long chatId : owners) {
            if (telegramApi.sendMessage(chatId, text, null).isPresent()) sent++;
        }
        if (sent == 0) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TELEGRAM_OTP_FAILED",
                    "Could not send OTP to Telegram (open the bot and tap /start first)");
        }
    }

    @Transactional(readOnly = true)
    public TokenPair refresh(String refreshToken) {
        return refresh(refreshToken, null);
    }

    @Transactional(readOnly = true)
    public TokenPair refresh(String refreshToken, String ip) {
        var claims = jwtService.verify(refreshToken, JwtService.TYPE_REFRESH)
                .orElseThrow(() -> ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in"));
        Admin admin = adminRepository.findById(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in"));
        if (admin.getTokenVersion() != claims.tokenVersion() || admin.isLocked(clock.instant())) {
            throw ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in");
        }
        if (!claims.approved()) {
            if (securityGuard != null) {
                securityGuard.reportUnapprovedAccess(admin.getEmail(), ip, "/api/admin/auth/refresh",
                        "Refresh attempted with unapproved session");
            }
            throw ApiException.unauthorized("APPROVAL_REQUIRED", "Admin approval required");
        }
        return issueTokens(admin, clock.instant(), true, claims.ip() != null ? claims.ip() : ip);
    }

    /** Invalidates every refresh and access token of this admin. */
    @Transactional
    public void logout(long adminId) {
        adminRepository.findById(adminId).ifPresent(a -> {
            int next = a.getTokenVersion() + 1;
            a.setTokenVersion(next);
            if (securityGuard != null) securityGuard.updateCachedTokenVersion(a.getId(), next);
        });
    }

    @Transactional
    public void setInitialPin(long adminId, String password, String newPin) {
        Admin admin = adminRepository.findByIdForUpdate(adminId).orElseThrow(() -> ApiException.notFound("Admin"));
        if (admin.hasPin()) {
            throw ApiException.badRequest("PIN_ALREADY_SET", "PIN is already set; use PUT /api/admin/auth/pin");
        }
        if (admin.isMustChangePassword()) {
            throw ApiException.badRequest("PASSWORD_RESET_REQUIRED",
                    "Reset your temporary password before setting a PIN");
        }
        if (!passwordEncoder.matches(password, admin.getPasswordHash())) {
            throw ApiException.badRequest("INVALID_CREDENTIALS", "Password is wrong");
        }
        admin.setPinHash(passwordEncoder.encode(newPin));
    }

    @Transactional
    public void changePin(long adminId, String currentPin, String password, String newPin) {
        Admin admin = adminRepository.findByIdForUpdate(adminId).orElseThrow(() -> ApiException.notFound("Admin"));
        if (!admin.hasPin()) {
            throw ApiException.badRequest("PIN_NOT_SET", "PIN is not set yet; use POST /api/admin/auth/pin");
        }
        if (!passwordEncoder.matches(password, admin.getPasswordHash())
                || !passwordEncoder.matches(currentPin, admin.getPinHash())) {
            throw ApiException.badRequest("INVALID_CREDENTIALS", "Current PIN or password is wrong");
        }
        admin.setPinHash(passwordEncoder.encode(newPin));
    }

    @Transactional
    public void changePassword(long adminId, String currentPassword, String newPassword) {
        Admin admin = adminRepository.findByIdForUpdate(adminId).orElseThrow(() -> ApiException.notFound("Admin"));
        if (!passwordEncoder.matches(currentPassword, admin.getPasswordHash())) {
            throw ApiException.badRequest("INVALID_CREDENTIALS", "Current password is wrong");
        }
        admin.setPasswordHash(passwordEncoder.encode(newPassword));
        admin.setMustChangePassword(false);
        // sign out other sessions
        int next = admin.getTokenVersion() + 1;
        admin.setTokenVersion(next);
        if (securityGuard != null) securityGuard.updateCachedTokenVersion(admin.getId(), next);
    }

    @Transactional(readOnly = true)
    public AdminInfo me(long adminId) {
        Admin a = adminRepository.findById(adminId).orElseThrow(() -> ApiException.notFound("Admin"));
        return new AdminInfo(a.getId(), a.getEmail(), a.getName(), a.isMustChangePassword(), a.hasPin());
    }

    @Transactional(readOnly = true)
    public PageResponse<AuthDtos.LoginLogDto> loginLogs(int page, int size) {
        return PageResponse.of(loginLogRepository.findAllByOrderByCreatedAtDesc(
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100))), AuthDtos.LoginLogDto::of);
    }

    private TokenPair issueTokens(Admin admin, Instant now) {
        return issueTokens(admin, now, true, null);
    }

    private TokenPair issueTokens(Admin admin, Instant now, boolean approved, String ip) {
        if (securityGuard != null) {
            securityGuard.updateCachedTokenVersion(admin.getId(), admin.getTokenVersion());
        }
        String access = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_ACCESS,
                admin.getTokenVersion(), approved, ip);
        String refresh = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_REFRESH,
                admin.getTokenVersion(), approved, ip);
        return new TokenPair(access, now.plus(jwtService.ttl(JwtService.TYPE_ACCESS)),
                refresh, now.plus(jwtService.ttl(JwtService.TYPE_REFRESH)),
                new AdminInfo(admin.getId(), admin.getEmail(), admin.getName(), admin.isMustChangePassword(), admin.hasPin()));
    }

    private ApiException locked(Instant until) {
        Map<String, Object> details = new HashMap<>();
        details.put("lockedUntil", until.toString());
        details.put("remainingAttempts", 0);
        return new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                "Too many wrong PIN attempts. Account locked until " + until, details);
    }
}
