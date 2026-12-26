package com.shop.application.product.dto;

import com.shop.application.product.entity.Product;
import com.shop.application.product.entity.PromotionEvent;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class PromotionEventDtos {

    private PromotionEventDtos() {
    }

    public record PromoProductSummary(
            long id,
            String name,
            String brand,
            String image,
            BigDecimal retailPrice,
            BigDecimal computedSalePrice) {

        public static PromoProductSummary of(Product p, PromotionEvent ev) {
            String img = p.getImages() == null || p.getImages().isEmpty() ? null : p.getImages().get(0);
            return new PromoProductSummary(
                    p.getId(),
                    p.getName(),
                    p.getBrand(),
                    img,
                    p.getRetailPrice(),
                    ev.salePriceFor(p.getRetailPrice()));
        }
    }

    public record PromotionEventDto(
            long id,
            String name,
            String discountType,
            BigDecimal discountValue,
            String applyMode,
            Instant startsAt,
            Instant endsAt,
            boolean enabled,
            String status,
            List<Long> productIds,
            List<PromoProductSummary> products,
            Instant createdAt,
            Instant updatedAt) {

        public static PromotionEventDto of(PromotionEvent ev) {
            Instant now = Instant.now();
            List<PromoProductSummary> items = ev.getProducts().stream()
                    .map(p -> PromoProductSummary.of(p, ev))
                    .toList();
            List<Long> ids = ev.getProducts().stream().map(Product::getId).toList();
            return new PromotionEventDto(
                    ev.getId(),
                    ev.getName(),
                    ev.getDiscountType(),
                    ev.getDiscountValue(),
                    ev.getApplyMode() == null ? "RETAIL" : ev.getApplyMode(),
                    ev.getStartsAt(),
                    ev.getEndsAt(),
                    ev.isEnabled(),
                    ev.statusAt(now),
                    ids,
                    items,
                    ev.getCreatedAt(),
                    ev.getUpdatedAt());
        }
    }

    public record PromotionEventInput(
            @NotBlank @Size(max = 120) String name,
            @NotBlank String discountType,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal discountValue,
            String applyMode,
            Instant startsAt,
            Instant endsAt,
            Boolean enabled,
            @NotNull @Size(min = 1, max = 500) List<Long> productIds) {
    }

    public record EnabledRequest(@NotNull Boolean enabled) {
    }
}
