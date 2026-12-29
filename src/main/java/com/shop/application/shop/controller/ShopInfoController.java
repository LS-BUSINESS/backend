package com.shop.application.shop.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.application.storage.service.StorageService;
import com.shop.application.upload.service.UploadService;
import com.shop.common.ApiException;
import com.shop.config.AppProperties;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Public shop settings so the frontend image is not tied to one shop/domain. */
@Tag(name = "Shop")
@RestController
@RequiredArgsConstructor
public class ShopInfoController {

    private final AppProperties props;
    private final StorageService storage;
    private final ObjectMapper objectMapper;

    public record SideBannerItem(String imageUrl, String link) {
    }

    public record ShopInfo(String shopName, String siteUrl, String currency, String phone, String address,
                           String facebook, String instagram, String telegram, String tiktok, String botUsername,
                           String paymentLink, String logoUrl, String uiTemplate, String uiIntro,
                           boolean sideBannersEnabled, String sideBannerLeftUrl, String sideBannerRightUrl,
                           String sideBannerRight2Url,
                           String sideBannerLeftLink, String sideBannerRightLink, String sideBannerRight2Link,
                           List<SideBannerItem> sideBannerLeftItems, List<SideBannerItem> sideBannerRightItems,
                           boolean buyEnabled,
                           BigDecimal wholesaleMinOrder, int orderTtlMinutes) {
    }

    @GetMapping("/api/shop")
    public ShopInfo info() {
        var c = props.getContact();
        String logoKey = c.getLogoObject();
        String logoUrl = (logoKey != null && !logoKey.isBlank())
                ? "/api/shop/logo?v=" + Math.abs(logoKey.hashCode())
                : "/ls.png";
        String leftKey = props.getSideBannerLeftObject();
        String leftUrl = (leftKey != null && !leftKey.isBlank())
                ? "/api/shop/side-banner/left?v=" + Math.abs(leftKey.hashCode())
                : null;
        String rightKey = props.getSideBannerRightObject();
        String rightUrl = (rightKey != null && !rightKey.isBlank())
                ? "/api/shop/side-banner/right?v=" + Math.abs(rightKey.hashCode())
                : null;
        String right2Key = props.getSideBannerRight2Object();
        String right2Url = (right2Key != null && !right2Key.isBlank())
                ? "/api/shop/side-banner/right2?v=" + Math.abs(right2Key.hashCode())
                : null;
        List<SideBannerItem> leftItems = parseSideBannerItems(props.getSideBannerLeftItems());
        if (leftItems.isEmpty() && leftUrl != null) {
            leftItems = List.of(new SideBannerItem(leftUrl, props.getSideBannerLeftLink()));
        }
        List<SideBannerItem> rightItems = parseSideBannerItems(props.getSideBannerRightItems());
        if (rightItems.isEmpty()) {
            List<SideBannerItem> fallbackRight = new ArrayList<>();
            if (rightUrl != null) fallbackRight.add(new SideBannerItem(rightUrl, props.getSideBannerRightLink()));
            if (right2Url != null) fallbackRight.add(new SideBannerItem(right2Url, props.getSideBannerRight2Link()));
            rightItems = fallbackRight;
        }
        String template = resolveActiveTemplate();
        return new ShopInfo(props.getShopName(), props.site(), "USD", c.getPhone(), c.getAddress(),
                c.getFacebook(), c.getInstagram(), c.getTelegram(), c.getTiktok(), props.getTelegram().username(),
                props.getKhqr().getPaymentLink(), logoUrl, template, props.getUiIntro(),
                props.isSideBannersEnabled(), leftUrl, rightUrl, right2Url,
                props.getSideBannerLeftLink(), props.getSideBannerRightLink(), props.getSideBannerRight2Link(),
                leftItems, rightItems,
                props.isBuyEnabled(),
                props.getOrder().getWholesaleMinOrder(),
                props.getOrder().getTtlMinutes());
    }

    private List<SideBannerItem> parseSideBannerItems(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<SideBannerItem> parsed = objectMapper.readValue(raw, new TypeReference<>() {});
            return parsed.stream()
                    .filter(item -> item != null && item.imageUrl() != null && !item.imageUrl().isBlank())
                    .map(item -> new SideBannerItem(item.imageUrl().trim(), item.link() == null ? "" : item.link().trim()))
                    .toList();
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /** Evaluates optional start/end schedule in Asia/Phnom_Penh; falls back to "none" outside the window. */
    private String resolveActiveTemplate() {
        String template = props.getUiTemplate();
        if (template == null || template.isBlank() || "none".equalsIgnoreCase(template) || "default".equalsIgnoreCase(template)) {
            return "none";
        }
        ZonedDateTime now = ZonedDateTime.now(props.zone());
        ZonedDateTime start = parsePhnomPenh(props.getUiTemplateStartsAt(), false);
        ZonedDateTime end = parsePhnomPenh(props.getUiTemplateEndsAt(), true);
        if (start != null && now.isBefore(start)) {
            return "none";
        }
        if (end != null && now.isAfter(end)) {
            return "none";
        }
        return template;
    }

    private ZonedDateTime parsePhnomPenh(String raw, boolean endOfDay) {
        if (raw == null || raw.isBlank()) return null;
        try {
            String trimmed = raw.trim();
            if (trimmed.length() == 10) {
                LocalDate d = LocalDate.parse(trimmed);
                return (endOfDay ? d.atTime(23, 59, 59) : d.atStartOfDay()).atZone(props.zone());
            }
            return LocalDateTime.parse(trimmed).atZone(props.zone());
        } catch (Exception ignored) {
            return null;
        }
    }

    @GetMapping("/api/shop/logo")
    public ResponseEntity<byte[]> logo(@RequestParam(required = false) String v) {
        String key = props.getContact().getLogoObject();
        if (key == null || key.isBlank()) {
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create("/ls.png"))
                    .cacheControl(CacheControl.noCache())
                    .build();
        }
        byte[] bytes = storage.getBytes(key).orElseThrow(() -> ApiException.notFound("Shop logo"));
        String ext = UploadService.detectExtension(bytes);
        MediaType type = MediaType.parseMediaType(UploadService.contentType(ext == null ? "png" : ext));
        CacheControl cc = (v != null && !v.isBlank())
                ? CacheControl.maxAge(Duration.ofDays(7)).cachePublic()
                : CacheControl.noCache();
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(cc)
                .body(bytes);
    }

    @GetMapping("/api/shop/side-banner/{side}")
    public ResponseEntity<byte[]> sideBanner(@PathVariable String side, @RequestParam(required = false) String v) {
        String key;
        if ("left".equalsIgnoreCase(side)) {
            key = props.getSideBannerLeftObject();
        } else if ("right".equalsIgnoreCase(side)) {
            key = props.getSideBannerRightObject();
        } else if ("right2".equalsIgnoreCase(side)) {
            key = props.getSideBannerRight2Object();
        } else {
            throw ApiException.notFound("Side banner");
        }
        if (key == null || key.isBlank()) {
            throw ApiException.notFound("Side banner");
        }
        byte[] bytes = storage.getBytes(key).orElseThrow(() -> ApiException.notFound("Side banner"));
        String ext = UploadService.detectExtension(bytes);
        MediaType type = MediaType.parseMediaType(UploadService.contentType(ext == null ? "png" : ext));
        CacheControl cc = (v != null && !v.isBlank())
                ? CacheControl.maxAge(Duration.ofDays(7)).cachePublic()
                : CacheControl.noCache();
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(cc)
                .body(bytes);
    }
}
