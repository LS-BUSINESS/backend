package com.shop.application.settings.controller;

import com.shop.application.settings.service.SeedCleanupService;
import com.shop.application.settings.service.SettingsService;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import com.shop.application.payment.service.BakongPaymentChecker;
import com.shop.application.payment.service.KhqrService;
import com.shop.config.security.AdminPrincipal;
import com.shop.application.storage.service.StorageService;
import com.shop.application.telegram.service.TelegramApi;
import com.shop.application.telegram.service.TelegramMessages;
import com.shop.application.upload.service.UploadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Admin "Mode of Operation" (MOP) endpoints: edit contact & social links,
 * Telegram bot config,
 * Bakong / KHQR payment settings, and upload/remove the static KHQR fallback
 * image in MinIO.
 */
@Tag(name = "Admin settings")
@RestController
@RequestMapping("/api/admin/settings")
@RequiredArgsConstructor
public class AdminSettingsController {

    private final SettingsService settingsService;
    private final SeedCleanupService seedCleanupService;
    private final KhqrService khqrService;
    private final BakongPaymentChecker bakongChecker;
    private final StorageService storage;
    private final TelegramApi telegramApi;
    private final TelegramMessages telegramMessages;
    private final AppProperties props;

    public record SettingsResponse(
            List<SettingsService.FieldView> fields,
            BakongPaymentChecker.Status bakong,
            boolean hasStaticKhqrImage,
            boolean hasShopLogo,
            boolean hasLeftSideBanner,
            boolean hasRightSideBanner,
            boolean hasRight2SideBanner,
            boolean hasSeedData) {
    }

    public record UpdateRequest(Map<String, String> values, List<String> reset) {
    }

    public record TestResult(int sentCount, int targetCount) {
    }

    @Operation(summary = "List all Mode of Operation (MOP) settings and Bakong checker status")
    @GetMapping
    public SettingsResponse get() {
        String logo = props.getContact().getLogoObject();
        boolean hasLogo = logo != null && !logo.isBlank();
        String leftBanner = props.getSideBannerLeftObject();
        boolean hasLeft = leftBanner != null && !leftBanner.isBlank();
        String rightBanner = props.getSideBannerRightObject();
        boolean hasRight = rightBanner != null && !rightBanner.isBlank();
        String right2Banner = props.getSideBannerRight2Object();
        boolean hasRight2 = right2Banner != null && !right2Banner.isBlank();
        return new SettingsResponse(settingsService.view(), bakongChecker.status(),
                khqrService.hasStaticImage(), hasLogo, hasLeft, hasRight, hasRight2, seedCleanupService.hasSeedData());
    }

    @Operation(summary = "Save or reset Mode of Operation (MOP) settings")
    @PutMapping
    public SettingsResponse update(@RequestBody UpdateRequest body, @AuthenticationPrincipal AdminPrincipal admin) {
        Map<String, String> values = body == null ? Map.of() : body.values();
        List<String> reset = body == null ? List.of() : body.reset();
        settingsService.update(values, reset, admin.actorLabel());
        return get();
    }

    @Operation(summary = "Upload static KHQR fallback image (stored in MinIO)")
    @PostMapping(value = "/khqr-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SettingsResponse uploadKhqrImage(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AdminPrincipal admin) {
        UploadService.Image img = UploadService.readImage(file);
        String key = "khqr/static-" + UploadService.randomName() + "." + img.extension();
        storage.put(key, img.bytes(), img.contentType());
        String previous = settingsService.setStaticKhqrImage(key, admin.actorLabel());
        if (previous != null && !previous.isBlank() && !previous.equals(key)) {
            storage.delete(previous);
        }
        return get();
    }

    @Operation(summary = "Remove uploaded static KHQR fallback image")
    @DeleteMapping("/khqr-image")
    public SettingsResponse deleteKhqrImage(@AuthenticationPrincipal AdminPrincipal admin) {
        String previous = settingsService.setStaticKhqrImage(null, admin.actorLabel());
        if (previous != null && !previous.isBlank()) {
            storage.delete(previous);
        }
        return get();
    }

    @Operation(summary = "Preview current static KHQR image")
    @GetMapping("/khqr-image")
    public ResponseEntity<byte[]> getKhqrImage() {
        byte[] bytes = khqrService.staticImage()
                .orElseThrow(() -> ApiException.notFound("Static KHQR image"));
        String ext = UploadService.detectExtension(bytes);
        MediaType type = MediaType.parseMediaType(UploadService.contentType(ext == null ? "png" : ext));
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(CacheControl.noStore())
                .body(bytes);
    }

    @Operation(summary = "Upload custom shop logo (stored in MinIO)")
    @PostMapping(value = "/shop-logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SettingsResponse uploadShopLogo(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AdminPrincipal admin) {
        UploadService.Image img = UploadService.readImage(file);
        String key = "branding/logo-" + UploadService.randomName() + "." + img.extension();
        storage.put(key, img.bytes(), img.contentType());
        String previous = settingsService.setShopLogo(key, admin.actorLabel());
        if (previous != null && !previous.isBlank() && !previous.equals(key)) {
            storage.delete(previous);
        }
        return get();
    }

    @Operation(summary = "Reset custom shop logo back to default")
    @DeleteMapping("/shop-logo")
    public SettingsResponse deleteShopLogo(@AuthenticationPrincipal AdminPrincipal admin) {
        String previous = settingsService.setShopLogo(null, admin.actorLabel());
        if (previous != null && !previous.isBlank()) {
            storage.delete(previous);
        }
        return get();
    }

    @Operation(summary = "Upload custom left or right storefront side poster (stored in MinIO)")
    @PostMapping(value = "/side-banner/{side}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SettingsResponse uploadSideBanner(@PathVariable String side,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AdminPrincipal admin) {
        String normalized = side == null ? "" : side.trim().toLowerCase();
        if (!normalized.equals("left") && !normalized.equals("right") && !normalized.equals("right2")) {
            throw ApiException.badRequest("INVALID_SIDE", "side must be 'left', 'right', or 'right2'");
        }
        UploadService.Image img = UploadService.readImage(file);
        String key = "branding/side-" + normalized + "-" + UploadService.randomName() + "." + img.extension();
        storage.put(key, img.bytes(), img.contentType());
        String previous = settingsService.setSideBanner(normalized, key, admin.actorLabel());
        if (previous != null && !previous.isBlank() && !previous.equals(key)) {
            storage.delete(previous);
        }
        return get();
    }

    @Operation(summary = "Reset custom left or right storefront side poster back to default template")
    @DeleteMapping("/side-banner/{side}")
    public SettingsResponse deleteSideBanner(@PathVariable String side,
            @AuthenticationPrincipal AdminPrincipal admin) {
        String normalized = side == null ? "" : side.trim().toLowerCase();
        String previous = settingsService.setSideBanner(normalized, null, admin.actorLabel());
        if (previous != null && !previous.isBlank()) {
            storage.delete(previous);
        }
        return get();
    }

    @Operation(summary = "Remove sample seed data (banners, sample products, unused sample categories)")
    @PostMapping("/seed-data/remove")
    public SeedCleanupService.Result removeSeedData(@AuthenticationPrincipal AdminPrincipal admin) {
        return seedCleanupService.removeSeedData(admin.actorLabel());
    }

    @Operation(summary = "Restore sample demo data (categories, 12 sample products with tiers, and 3 banners)")
    @PostMapping("/seed-data/restore")
    public SeedCleanupService.RestoreResult restoreSeedData(@AuthenticationPrincipal AdminPrincipal admin) {
        return seedCleanupService.restoreSeedData(admin.actorLabel());
    }

    @Operation(summary = "Send a test Telegram message to configured owner chats and admin channel")
    @PostMapping("/telegram/test")
    public TestResult testTelegram(@AuthenticationPrincipal AdminPrincipal admin) {
        if (!telegramApi.hasToken()) {
            throw ApiException.badRequest("TELEGRAM_DISABLED", "Telegram bot token is not configured");
        }
        Set<Long> targets = new LinkedHashSet<>(props.getTelegram().ownerIds());
        Long channel = props.getTelegram().adminChannel();
        if (channel != null)
            targets.add(channel);
        if (targets.isEmpty()) {
            throw ApiException.badRequest("NO_TARGETS", "No owner chat IDs or admin channel ID configured");
        }
        String text = telegramMessages.testMessage(admin.actorLabel());
        int sent = 0;
        for (Long chatId : targets) {
            if (telegramApi.sendMessage(chatId, text, null).isPresent())
                sent++;
        }
        return new TestResult(sent, targets.size());
    }
}
