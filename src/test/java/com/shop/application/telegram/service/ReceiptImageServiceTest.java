package com.shop.application.telegram.service;

import com.shop.application.order.entity.Order;
import com.shop.application.order.entity.OrderItem;
import com.shop.application.order.entity.SellingMode;
import com.shop.config.AppProperties;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReceiptImageServiceTest {

    @Test
    void rendersValidMonochromePngReceiptWithItemsAndQr() throws Exception {
        AppProperties props = new AppProperties();
        props.setShopName("LS Beauty");
        props.setSiteUrl("https://lsbeauty.shop");
        props.getContact().setAddress("Street 271, Phnom Penh, Cambodia");
        props.getContact().setPhone("+855 78649547");

        Clock clock = Clock.fixed(Instant.parse("2026-12-26T16:54:00Z"), ZoneOffset.UTC);
        ReceiptImageService svc = new ReceiptImageService(null, props, clock);

        Order order = new Order();
        order.setOrderNumber("LSB-849201");
        order.setMode(SellingMode.RETAIL);
        order.setCustomerName("Sokha Dara");
        order.setPhone("+855 12 345 678");
        order.setSubtotal(new BigDecimal("67.30"));
        order.setDiscount(new BigDecimal("2.30"));
        order.setTotal(new BigDecimal("65.00"));
        order.setConfirmedAt(clock.instant());
        order.setConfirmedBy("Owner");

        OrderItem i1 = new OrderItem();
        i1.setProductName("Advanced Snail 96 Mucin Power Essence 100ml");
        i1.setQty(2);
        i1.setUnitPrice(new BigDecimal("15.90"));
        i1.setSubtotal(new BigDecimal("31.80"));

        OrderItem i2 = new OrderItem();
        i2.setProductName("Water Sleeping Mask 70ml");
        i2.setQty(1);
        i2.setUnitPrice(new BigDecimal("22.00"));
        i2.setSubtotal(new BigDecimal("22.00"));

        order.setItems(List.of(i1, i2));

        byte[] png = svc.render(order, "https://lsbeauty.shop/order/LSB-849201?t=demo");
        assertThat(png).isNotEmpty();

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(decoded).isNotNull();
        assertThat(decoded.getWidth()).isEqualTo(760);
        assertThat(decoded.getHeight()).isGreaterThan(900);
    }
}
