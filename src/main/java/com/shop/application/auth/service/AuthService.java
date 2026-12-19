package com.shop.application.auth.service;

import com.shop.application.auth.dto.AuthDtos;
import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.entity.LoginLog;
import com.shop.application.auth.repository.AdminRepository;
import com.shop.application.auth.repository.LoginLogRepository;

import com.shop.application.auth.dto.AuthDtos.AdminInfo;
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

/**
 * Two-step admin login:
 * - First login (temp password): password -> 6-digit Telegram OTP -> access + refresh tokens -> set new password & PIN.
 * - Normal login: password -> pin-pending token -> 4-digit PIN -> access + refresh tokens.
 */
@Slf4j
@Service
public class AuthService {

    private static final SecureRandom OTP_RANDOM = new SecureRandom();

    private final AdminRepository adminRepository;
    private final LoginLogRepository loginLogRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TelegramApi telegramApi;
    private final AppProperties props;
    private final Clock clock;

    @Autowired
    public AuthService(AdminRepository adminRepository, LoginLogRepository loginLogRepository,
                       PasswordEncoder passwordEncoder, JwtService jwtService, TelegramApi telegramApi,
                       AppProperties props, Clock clock) {
        this.adminRepository = adminRepository;
        this.loginLogRepository = loginLogRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.telegramApi = telegramApi;
        this.props = props;
        this.clock = clock;
    }

    /** Backwards-compatible constructor for unit tests without TelegramApi. */
    AuthService(AdminRepository adminRepository, LoginLogRepository loginLogRepository,
                PasswordEncoder passwordEncoder, JwtService jwtService, AppProperties props, Clock clock) {
        this(adminRepository, loginLogRepository, passwordEncoder, jwtService, null, props, clock);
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
        if (admin.isLocked(now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), normalized, ip, LoginLog.Step.PASSWORD, false, now));
            throw locked(admin.getLockedUntil());
        }
        loginLogRepository.save(LoginLog.of(admin.getId(), normalized, ip, LoginLog.Step.PASSWORD, true, now));
        if (admin.isMustChangePassword()) {
            String otp = String.format("%06d", OTP_RANDOM.nextInt(1_000_000));
            Duration otpTtl = jwtService.ttl(JwtService.TYPE_OTP_PENDING);
            admin.setOtpHash(passwordEncoder.encode(otp));
            admin.setOtpExpiresAt(now.plus(otpTtl));
            adminRepository.save(admin);
            sendOtpToTelegram(admin.getEmail(), otp);
            String token = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_OTP_PENDING,
                    admin.getTokenVersion());
            return new PinChallenge(token, now.plus(otpTtl), 6, false, true, null);
        }
        if (!admin.hasPin()) {
            return new PinChallenge(null, null, 0, false, false, issueTokens(admin, now));
        }
        String token = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_PIN_PENDING,
                admin.getTokenVersion());
        return new PinChallenge(token, now.plus(jwtService.ttl(JwtService.TYPE_PIN_PENDING)), 4, true, false, null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair verifyPin(String pinToken, String pin, String ip) {
        Instant now = clock.instant();
        var claims = jwtService.verify(pinToken, JwtService.TYPE_PIN_PENDING)
                .orElseThrow(() -> ApiException.unauthorized("PIN_SESSION_EXPIRED",
                        "Your login session expired, please sign in again"));
        Admin admin = adminRepository.findByIdForUpdate(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("PIN_SESSION_EXPIRED", "Please sign in again"));
        if (!admin.hasPin()) {
            throw ApiException.badRequest("PIN_NOT_SET", "PIN is not set yet");
        }

        int maxAttempts = props.getAdmin().getPinMaxAttempts();
        if (admin.isLocked(now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            throw locked(admin.getLockedUntil());
        }

        if (!passwordEncoder.matches(pin, admin.getPinHash())) {
            int attempts = admin.getFailedPinAttempts() + 1;
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            if (attempts >= maxAttempts) {
                admin.setFailedPinAttempts(0);
                admin.setLockedUntil(now.plus(Duration.ofMinutes(props.getAdmin().getPinLockMinutes())));
                adminRepository.save(admin);
                log.warn("Admin {} locked after {} wrong PIN attempts (ip {})", admin.getEmail(), maxAttempts, ip);
                throw locked(admin.getLockedUntil());
            }
            admin.setFailedPinAttempts(attempts);
            adminRepository.save(admin);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PIN", "Wrong PIN",
                    Map.of("remainingAttempts", maxAttempts - attempts));
        }

        admin.setFailedPinAttempts(0);
        admin.setLockedUntil(null);
        adminRepository.save(admin);
        loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, true, now));
        return issueTokens(admin, now);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TokenPair verifyOtp(String otpToken, String otp, String ip) {
        Instant now = clock.instant();
        var claims = jwtService.verify(otpToken, JwtService.TYPE_OTP_PENDING)
                .orElseThrow(() -> ApiException.unauthorized("OTP_SESSION_EXPIRED",
                        "Your verification session expired, please sign in again"));
        Admin admin = adminRepository.findByIdForUpdate(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("OTP_SESSION_EXPIRED", "Please sign in again"));

        int maxAttempts = props.getAdmin().getPinMaxAttempts();
        if (admin.isLocked(now)) {
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            throw locked(admin.getLockedUntil());
        }
        if (admin.getOtpHash() == null || admin.getOtpExpiresAt() == null || !admin.getOtpExpiresAt().isAfter(now)) {
            throw ApiException.unauthorized("OTP_EXPIRED", "OTP expired, please sign in again");
        }
        if (!passwordEncoder.matches(otp, admin.getOtpHash())) {
            int attempts = admin.getFailedPinAttempts() + 1;
            loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, false, now));
            if (attempts >= maxAttempts) {
                admin.setFailedPinAttempts(0);
                admin.setLockedUntil(now.plus(Duration.ofMinutes(props.getAdmin().getPinLockMinutes())));
                admin.setOtpHash(null);
                admin.setOtpExpiresAt(null);
                adminRepository.save(admin);
                log.warn("Admin {} locked after {} wrong OTP attempts (ip {})", admin.getEmail(), maxAttempts, ip);
                throw locked(admin.getLockedUntil());
            }
            admin.setFailedPinAttempts(attempts);
            adminRepository.save(admin);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_OTP", "Wrong OTP code",
                    Map.of("remainingAttempts", maxAttempts - attempts));
        }

        admin.setFailedPinAttempts(0);
        admin.setLockedUntil(null);
        admin.setOtpHash(null);
        admin.setOtpExpiresAt(null);
        adminRepository.save(admin);
        loginLogRepository.save(LoginLog.of(admin.getId(), admin.getEmail(), ip, LoginLog.Step.PIN, true, now));
        return issueTokens(admin, now);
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

    private void sendOtpToTelegram(String email, String otp) {
        if (telegramApi == null || !telegramApi.hasToken()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TELEGRAM_NOT_CONFIGURED",
                    "Telegram bot is not configured to deliver OTP");
        }
        var owners = props.getTelegram().ownerIds();
        if (owners.isEmpty()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TELEGRAM_OWNERS_EMPTY",
                    "TELEGRAM_OWNER_CHAT_IDS is empty; cannot send OTP");
        }
        String text = "🔐 <b>Admin First-Login OTP</b>\n\nAccount: <code>" + email + "</code>\n"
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
        var claims = jwtService.verify(refreshToken, JwtService.TYPE_REFRESH)
                .orElseThrow(() -> ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in"));
        Admin admin = adminRepository.findById(claims.adminId())
                .orElseThrow(() -> ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in"));
        if (admin.getTokenVersion() != claims.tokenVersion() || admin.isLocked(clock.instant())) {
            throw ApiException.unauthorized("REFRESH_INVALID", "Session expired, please sign in");
        }
        return issueTokens(admin, clock.instant());
    }

    /** Invalidates every refresh token of this admin. */
    @Transactional
    public void logout(long adminId) {
        adminRepository.findById(adminId).ifPresent(a -> a.setTokenVersion(a.getTokenVersion() + 1));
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
        admin.setTokenVersion(admin.getTokenVersion() + 1);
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
        String access = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_ACCESS,
                admin.getTokenVersion());
        String refresh = jwtService.issue(admin.getId(), admin.getEmail(), JwtService.TYPE_REFRESH,
                admin.getTokenVersion());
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
