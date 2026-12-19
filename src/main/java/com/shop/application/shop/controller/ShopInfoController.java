package com.shop.application.shop.controller;

import com.shop.application.storage.service.StorageService;
import com.shop.application.upload.service.UploadService;
import com.shop.common.ApiException;
import com.shop.config.AppProperties;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Duration;

/** Public shop settings so the frontend image is not tied to one shop/domain. */
@Tag(name = "Shop")
@RestController
@RequiredArgsConstructor
public class ShopInfoController {

    private final AppProperties props;
    private final StorageService storage;

    public record ShopInfo(String shopName, String siteUrl, String currency, String phone, String address,
                           String facebook, String instagram, String telegram, String tiktok, String botUsername,
                           String paymentLink, String logoUrl, BigDecimal wholesaleMinOrder, int orderTtlMinutes) {
    }

    @GetMapping("/api/shop")
    public ShopInfo info() {
        var c = props.getContact();
        String logoKey = c.getLogoObject();
        String logoUrl = (logoKey != null && !logoKey.isBlank())
                ? "/api/shop/logo?v=" + Math.abs(logoKey.hashCode())
                : "/shop-profile.jpg";
        return new ShopInfo(props.getShopName(), props.site(), "USD", c.getPhone(), c.getAddress(),
                c.getFacebook(), c.getInstagram(), c.getTelegram(), c.getTiktok(), props.getTelegram().username(),
                props.getKhqr().getPaymentLink(), logoUrl, props.getOrder().getWholesaleMinOrder(),
                props.getOrder().getTtlMinutes());
    }

    @GetMapping("/api/shop/logo")
    public ResponseEntity<byte[]> logo() {
        String key = props.getContact().getLogoObject();
        if (key == null || key.isBlank()) {
            throw ApiException.notFound("Shop logo");
        }
        byte[] bytes = storage.getBytes(key).orElseThrow(() -> ApiException.notFound("Shop logo"));
        String ext = UploadService.detectExtension(bytes);
        MediaType type = MediaType.parseMediaType(UploadService.contentType(ext == null ? "png" : ext));
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .body(bytes);
    }
}
