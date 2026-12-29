package com.shop.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Data
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private String shopName = "LS Beauty";
    private String siteUrl = "http://localhost:3000";
    private String orderPrefix = "LSB";
    private String corsOrigins = "http://localhost:3000";
    private String timeZone = "Asia/Phnom_Penh";
    /** Active storefront & admin-login UI template: "none" (default) or an event key like "khmer-new-year", "christmas", "new-year-2027". */
    private String uiTemplate = "none";
    /** Optional start date/time (YYYY-MM-DD or YYYY-MM-DDTHH:mm) in Asia/Phnom_Penh for the active template. */
    private String uiTemplateStartsAt;
    /** Optional end date/time (YYYY-MM-DD or YYYY-MM-DDTHH:mm) in Asia/Phnom_Penh for the active template. */
    private String uiTemplateEndsAt;
    /** Opening animation of the storefront: "none" or an id from the frontend's intro registry. */
    private String uiIntro = "floral";
    /** Whether left & right storefront side poster banners are active (default: true). */
    private boolean sideBannersEnabled = true;
    /** Object key (in MinIO) of the custom left side poster; null uses built-in template. */
    private String sideBannerLeftObject;
    /** Object key (in MinIO) of the custom right side poster #1; null uses built-in template. */
    private String sideBannerRightObject;
    /** Object key (in MinIO) of the custom right side poster #2; null uses built-in template. */
    private String sideBannerRight2Object;
    /** Optional click link URL for the left side poster. */
    private String sideBannerLeftLink;
    /** Optional click link URL for the right side poster #1. */
    private String sideBannerRightLink;
    /** Optional click link URL for the right side poster #2. */
    private String sideBannerRight2Link;
    /** Dynamic JSON array of left side posters: [{"imageUrl":"/uploads/...","link":"/products"}]. */
    private String sideBannerLeftItems;
    /** Dynamic JSON array of right side posters: [{"imageUrl":"/uploads/...","link":"/products"}]. */
    private String sideBannerRightItems;
    /** Whether storefront buy / add-to-cart / checkout actions are enabled (default: true). */
    private boolean buyEnabled = true;
    /** Comma-separated list of IPs blocked from accessing /api/admin/** (persisted in app_settings). */
    private String blockedAdminIps = "";

    private Contact contact = new Contact();
    private Order order = new Order();
    private Jwt jwt = new Jwt();
    private Admin admin = new Admin();
    private Khqr khqr = new Khqr();
    private Telegram telegram = new Telegram();
    private Storage storage = new Storage();
    private Settings settings = new Settings();

    public ZoneId zone() {
        return ZoneId.of(timeZone);
    }

    /** Site URL without a trailing slash. */
    public String site() {
        return siteUrl.endsWith("/") ? siteUrl.substring(0, siteUrl.length() - 1) : siteUrl;
    }

    public List<String> corsOriginList() {
        return Arrays.stream(corsOrigins.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    @Data
    public static class Contact {
        private String phone;
        private String address;
        private String facebook;
        private String instagram;
        private String telegram;
        private String tiktok;
        /** Object key (in MinIO) of the custom shop logo uploaded from MOP; null uses default. */
        private String logoObject;
    }

    @Data
    public static class Storage {
        private String endpoint = "http://localhost:9000";
        private String accessKey;
        private String secretKey;
        private String bucket = "shop";
        private String legacyUploadDir;
    }

    @Data
    public static class Settings {
        private String encryptionKey;
    }

    @Data
    public static class Order {
        private int ttlMinutes = 30;
        private int rejectExtensionMinutes = 15;
        private int reminderBeforeMinutes = 10;
        /** Minimum order total (USD) for WHOLESALE orders. */
        private BigDecimal wholesaleMinOrder = new BigDecimal("300");
    }

    @Data
    public static class Jwt {
        private String secret;
        private Duration accessTtl = Duration.ofHours(24);
        private Duration refreshTtl = Duration.ofDays(7);
        private Duration pinPendingTtl = Duration.ofMinutes(5);
    }

    @Data
    public static class Admin {
        private String email;
        private String password;
        private String pin;
        private String portalKey;
        private int pinMaxAttempts = 5;
        private int pinLockMinutes = 15;
    }

    @Data
    public static class Khqr {
        private String bakongAccountId;
        private String merchantName;
        private String merchantCity = "Phnom Penh";
        private String staticImagePath;
        /** Object key (in MinIO) of a static KHQR image uploaded from the MOP page; wins over staticImagePath. */
        private String staticImageObject;
        /** Optional external bank payment link URL (e.g. ABA PayWay / bank link). */
        private String paymentLink;
        private String bakongApiUrl = "https://api-bakong.nbc.gov.kh";
        private String bakongApiToken;
        private boolean autoCheck = true;
        private int checkIntervalSeconds = 2;

        public boolean isDynamicConfigured() {
            return bakongAccountId != null && !bakongAccountId.isBlank();
        }

        /** Automatic payment detection needs a dynamic KHQR (md5) and a Bakong API token. */
        public boolean isAutoCheckActive() {
            return autoCheck && isDynamicConfigured() && bakongApiToken != null && !bakongApiToken.isBlank();
        }

        public int intervalSeconds() {
            return Math.max(1, Math.min(3, checkIntervalSeconds));
        }
    }

    @Data
    public static class Telegram {
        private String botToken;
        private String botUsername;
        private String ownerChatIds;
        /** Channel / group id (e.g. -1001234567890) that lists successful payments for delivery. */
        private String adminChannelId;
        private String webhookUrl;
        private String webhookSecret;
        /** polling | webhook | disabled */
        private String mode = "polling";

        public boolean isEnabled() {
            return botToken != null && !botToken.isBlank() && !"disabled".equalsIgnoreCase(mode);
        }

        public String username() {
            if (botUsername == null) return "";
            return botUsername.startsWith("@") ? botUsername.substring(1) : botUsername.trim();
        }

        public Long adminChannel() {
            if (adminChannelId == null || !adminChannelId.trim().matches("-?\\d+")) return null;
            return Long.parseLong(adminChannelId.trim());
        }

        /** Owners plus the admin channel: chats whose buttons are trusted. */
        public Set<Long> trustedChatIds() {
            Long channel = adminChannel();
            if (channel == null) return ownerIds();
            var all = new java.util.HashSet<>(ownerIds());
            all.add(channel);
            return Set.copyOf(all);
        }

        public Set<Long> ownerIds() {
            if (ownerChatIds == null || ownerChatIds.isBlank()) return Set.of();
            return Arrays.stream(ownerChatIds.split(","))
                    .map(String::trim)
                    .filter(s -> s.matches("-?\\d+"))
                    .map(Long::parseLong)
                    .collect(Collectors.toUnmodifiableSet());
        }
    }
}
