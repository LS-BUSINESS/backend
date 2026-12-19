package com.shop.application.shop.controller;

import com.shop.config.AppProperties;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

/** Public shop settings so the frontend image is not tied to one shop/domain. */
@Tag(name = "Shop")
@RestController
@RequiredArgsConstructor
public class ShopInfoController {

    private final AppProperties props;

    public record ShopInfo(String shopName, String siteUrl, String currency, String phone, String address,
                           String facebook, String instagram, String telegram, String tiktok, String botUsername,
                           String paymentLink, BigDecimal wholesaleMinOrder, int orderTtlMinutes) {
    }

    @GetMapping("/api/shop")
    public ShopInfo info() {
        var c = props.getContact();
        return new ShopInfo(props.getShopName(), props.site(), "USD", c.getPhone(), c.getAddress(),
                c.getFacebook(), c.getInstagram(), c.getTelegram(), c.getTiktok(), props.getTelegram().username(),
                props.getKhqr().getPaymentLink(), props.getOrder().getWholesaleMinOrder(),
                props.getOrder().getTtlMinutes());
    }
}
