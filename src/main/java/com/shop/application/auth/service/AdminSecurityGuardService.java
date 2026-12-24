package com.shop.application.auth.service;

import com.shop.application.auth.entity.Admin;
import com.shop.application.auth.repository.AdminRepository;
import com.shop.application.settings.entity.AppSetting;
import com.shop.application.settings.repository.AppSettingRepository;
import com.shop.application.telegram.service.TelegramApi;
import com.shop.config.AppProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central admin security guard handling:
 * 1. Final Telegram owner approval step during admin login (Approve / Deny & Block IP).
 * 2. Jailbreak / unapproved admin access detection -> instant Telegram alert with 1-tap Force Logout & Block IP.
 * 3. Persistent IP blocklist (cached in memory + saved in app_settings) and Force Logout All.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminSecurityGuardService {

    private static final String BLOCKED_IPS_KEY = "security.blockedIps";
    private static final Duration APPROVAL_TTL = Duration.ofMinutes(5);
    private static final Duration ALERT_COOLDOWN = Duration.ofSeconds(60);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    public enum ApprovalStatus { PENDING, APPROVED, DENIED, EXPIRED }

    public static final class ApprovalRequest {
        private final String requestId;
        private final long adminId;
        private final String email;
        private final String ip;
        private final Instant expiresAt;
        private volatile ApprovalStatus status = ApprovalStatus.PENDING;
        private volatile boolean consumed = false;
        private volatile String decidedBy;

        public ApprovalRequest(String requestId, long adminId, String email, String ip, Instant expiresAt) {
            this.requestId = requestId;
            this.adminId = adminId;
            this.email = email;
            this.ip = ip;
            this.expiresAt = expiresAt;
        }

        public String requestId() { return requestId; }
        public long adminId() { return adminId; }
        public String email() { return email; }
        public String ip() { return ip; }
        public Instant expiresAt() { return expiresAt; }
        public ApprovalStatus status() { return status; }
        public String decidedBy() { return decidedBy; }
    }

    private final AdminRepository adminRepository;
    private final AppSettingRepository settingRepository;
    private final TelegramApi telegramApi;
    private final AppProperties props;
    private final Clock clock;

    private final Set<String> blockedIps = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, ApprovalRequest> approvals = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> alertCooldowns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Integer> tokenVersionCache = new ConcurrentHashMap<>();

    @PostConstruct
    void init() {
        settingRepository.findById(BLOCKED_IPS_KEY).ifPresent(row -> loadBlockedCsv(row.getValue()));
        loadBlockedCsv(props.getBlockedAdminIps());
    }

    private void loadBlockedCsv(String csv) {
        if (csv == null || csv.isBlank()) return;
        Arrays.stream(csv.split("[,\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .forEach(blockedIps::add);
    }

    // ------------------------------------------------------------------ IP blocklist

    public boolean isIpBlocked(String ip) {
        if (ip == null || ip.isBlank()) return false;
        return blockedIps.contains(ip.trim());
    }

    public List<String> listBlockedIps() {
        return blockedIps.stream().sorted().toList();
    }

    @Transactional
    public void blockIp(String ip, String reason, String actor) {
        if (ip == null || ip.isBlank()) return;
        String clean = ip.trim();
        if (clean.length() > 64) return;
        blockedIps.add(clean);
        persistBlockedIps(actor);
        log.warn("Admin IP {} BLOCKED by {} (reason: {})", clean, actor, reason);
    }

    @Transactional
    public boolean unblockIp(String ip, String actor) {
        if (ip == null || ip.isBlank()) return false;
        boolean removed = blockedIps.remove(ip.trim());
        if (removed) {
            persistBlockedIps(actor);
            log.info("Admin IP {} unblocked by {}", ip.trim(), actor);
        }
        return removed;
    }

    private void persistBlockedIps(String actor) {
        String csv = String.join(",", listBlockedIps());
        props.setBlockedAdminIps(csv);
        AppSetting row = settingRepository.findById(BLOCKED_IPS_KEY).orElseGet(AppSetting::new);
        row.setKey(BLOCKED_IPS_KEY);
        row.setValue(csv);
        row.setSecret(false);
        row.setUpdatedAt(clock.instant());
        row.setUpdatedBy(actor == null ? "system" : actor.substring(0, Math.min(actor.length(), 150)));
        settingRepository.save(row);
    }

    // ------------------------------------------------------------------ Token version & Force Logout

    /** Checks whether a JWT's token version is still valid (immediately rejects tokens after force logout). */
    public boolean isTokenVersionValid(long adminId, int tokenVersion) {
        Integer current = tokenVersionCache.computeIfAbsent(adminId, id ->
                adminRepository.findById(id).map(Admin::getTokenVersion).orElse(-1));
        return current >= 0 && current == tokenVersion;
    }

    public void updateCachedTokenVersion(long adminId, int version) {
        tokenVersionCache.put(adminId, version);
    }

    /** Immediately revokes EVERY active admin access & refresh token across all devices. */
    @Transactional
    public int forceLogoutAll(String reason, String actor) {
        List<Admin> admins = adminRepository.findAll();
        for (Admin a : admins) {
            int next = a.getTokenVersion() + 1;
            a.setTokenVersion(next);
            tokenVersionCache.put(a.getId(), next);
        }
        adminRepository.saveAll(admins);
        approvals.clear();
        log.warn("FORCE LOGOUT ALL executed by {} (reason: {}, admins affected: {})", actor, reason, admins.size());
        return admins.size();
    }

    // ------------------------------------------------------------------ Final Telegram Login Approval

    public boolean isTelegramApprovalAvailable() {
        return telegramApi != null && telegramApi.hasToken() && !props.getTelegram().ownerIds().isEmpty();
    }

    public ApprovalRequest createApprovalRequest(Admin admin, String ip) {
        pruneExpired();
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        String requestId = HexFormat.of().formatHex(bytes);
        Instant now = clock.instant();
        ApprovalRequest req = new ApprovalRequest(requestId, admin.getId(), admin.getEmail(), ip, now.plus(APPROVAL_TTL));
        approvals.put(requestId, req);

        String time = TIME_FMT.format(now.atZone(props.zone()));
        String text = "🛡️ <b>Final Admin Login Approval</b>\n\n"
                + "Account: <code>" + esc(admin.getEmail()) + "</code>\n"
                + "IP: <code>" + esc(ip) + "</code>\n"
                + "Time: " + time + "\n\n"
                + "Password, PIN &amp; OTP passed. Approve this sign-in?\n"
                + "⏳ Expires in 5 minutes.";

        Map<String, Object> kb = Map.of("inline_keyboard", List.of(
                List.of(
                        Map.of("text", "✅ Approve Login", "callback_data", "adm_ok:" + requestId),
                        Map.of("text", "🚫 Deny & Block IP", "callback_data", "adm_no:" + requestId)
                )));

        int sent = 0;
        for (Long chatId : props.getTelegram().ownerIds()) {
            if (telegramApi.sendMessage(chatId, text, kb).isPresent()) sent++;
        }
        if (sent == 0) {
            log.warn("Could not deliver Telegram approval request {} for {}", requestId, admin.getEmail());
        }
        return req;
    }

    public ApprovalRequest decideApproval(String requestId, boolean approve, String actor) {
        ApprovalRequest req = approvals.get(requestId);
        if (req == null) return null;
        if (req.expiresAt().isBefore(clock.instant())) {
            req.status = ApprovalStatus.EXPIRED;
            return req;
        }
        if (req.status != ApprovalStatus.PENDING) {
            return req;
        }
        req.decidedBy = actor;
        if (approve) {
            req.status = ApprovalStatus.APPROVED;
            log.info("Admin login {} APPROVED by {} (email={}, ip={})", requestId, actor, req.email(), req.ip());
        } else {
            req.status = ApprovalStatus.DENIED;
            blockIp(req.ip(), "Denied admin login approval", actor);
            log.warn("Admin login {} DENIED & IP {} blocked by {}", requestId, req.ip(), actor);
        }
        return req;
    }

    /** Polled by the login page; returns APPROVED once and marks consumed so it cannot be replayed. */
    public ApprovalStatus checkAndConsume(String requestId, long adminId, String ip) {
        ApprovalRequest req = approvals.get(requestId);
        if (req == null || req.adminId() != adminId) return ApprovalStatus.EXPIRED;
        if (req.expiresAt().isBefore(clock.instant())) {
            req.status = ApprovalStatus.EXPIRED;
            approvals.remove(requestId);
            return ApprovalStatus.EXPIRED;
        }
        if (req.status == ApprovalStatus.DENIED) {
            return ApprovalStatus.DENIED;
        }
        if (req.status == ApprovalStatus.APPROVED) {
            synchronized (req) {
                if (req.consumed) return ApprovalStatus.EXPIRED;
                req.consumed = true;
            }
            approvals.remove(requestId);
            return ApprovalStatus.APPROVED;
        }
        return ApprovalStatus.PENDING;
    }

    // ------------------------------------------------------------------ Jailbreak / Unapproved Access Alert

    /**
     * Alerts Telegram owners when an unapproved token or suspicious IP accesses /api/admin/**,
     * with one-tap "Force Logout All" and "Force Logout & Block IP" inline buttons.
     */
    public void reportUnapprovedAccess(String email, String ip, String path, String reason) {
        String key = (ip == null ? "unknown" : ip) + ":" + reason;
        Instant now = clock.instant();
        Instant last = alertCooldowns.get(key);
        if (last != null && last.plus(ALERT_COOLDOWN).isAfter(now)) {
            return;
        }
        alertCooldowns.put(key, now);
        log.warn("JAILBREAK / UNAPPROVED ADMIN ACCESS: email={} ip={} path={} reason={}", email, ip, path, reason);

        if (!isTelegramApprovalAvailable()) return;

        String time = TIME_FMT.format(now.atZone(props.zone()));
        String safeIp = (ip == null || ip.isBlank()) ? "unknown" : ip.trim();
        String text = "🚨 <b>SECURITY ALERT — Unapproved Admin Access</b>\n\n"
                + "Reason: <b>" + esc(reason) + "</b>\n"
                + "Account: <code>" + esc(email == null ? "anonymous" : email) + "</code>\n"
                + "IP: <code>" + esc(safeIp) + "</code>\n"
                + "Endpoint: <code>" + esc(path) + "</code>\n"
                + "Time: " + time + "\n\n"
                + "Tap below to immediately revoke all sessions or block this IP:";

        List<Map<String, Object>> buttons = new ArrayList<>();
        buttons.add(Map.of("text", "🔒 Force Logout All", "callback_data", "sec_lo:" + safeIp));
        if (!"unknown".equals(safeIp) && safeIp.length() <= 50) {
            buttons.add(Map.of("text", "🚫 Logout & Block IP", "callback_data", "sec_blk:" + safeIp));
        }
        Map<String, Object> kb = Map.of("inline_keyboard", List.of(buttons));

        for (Long chatId : props.getTelegram().ownerIds()) {
            telegramApi.sendMessage(chatId, text, kb);
        }
    }

    private void pruneExpired() {
        Instant now = clock.instant();
        approvals.entrySet().removeIf(e -> e.getValue().expiresAt().plusSeconds(60).isBefore(now));
        alertCooldowns.entrySet().removeIf(e -> e.getValue().plus(Duration.ofMinutes(10)).isBefore(now));
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
