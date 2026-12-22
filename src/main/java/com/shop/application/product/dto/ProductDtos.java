package com.shop.application.product.dto;

import com.shop.application.product.entity.PriceTier;
import com.shop.application.product.entity.Product;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

public final class ProductDtos {

    private ProductDtos() {
    }

    public record TierDto(int minBoxes, Integer maxBoxes, BigDecimal unitPrice) {
    }

    public record ProductDto(
            long id,
            String name,
            String brand,
            Long categoryId,
            String categoryName,
            String categorySlug,
            String description,
            String howToUse,
            List<String> images,
            BigDecimal retailPrice,
            BigDecimal salePrice,
            BigDecimal price,
            String discountType,
            BigDecimal discountValue,
            String promoEvent,
            Instant promoStartsAt,
            Instant promoEndsAt,
            boolean onPromotion,
            String promotionStatus,
            int unitsPerBox,
            int moq,
            int stock,
            boolean inStock,
            boolean featured,
            boolean active,
            List<TierDto> tiers,
            /* lowest wholesale price per box */
            BigDecimal wholesaleFromPrice,
            Instant createdAt,
            Instant updatedAt) {

        public static ProductDto of(Product p) {
            Instant now = Instant.now();
            List<TierDto> tiers = p.getTiers().stream()
                    .sorted(Comparator.comparingInt(PriceTier::getMinBoxes))
                    .map(t -> new TierDto(t.getMinBoxes(), t.getMaxBoxes(), t.getUnitPrice()))
                    .toList();
            BigDecimal effectiveSale = p.effectiveSalePrice(now);
            BigDecimal effectivePrice = effectiveSale != null ? effectiveSale : p.getRetailPrice();
            var activeEv = p.activePromotionEvent(now);
            String effectiveEventName = p.effectivePromoEvent(now);
            String effectiveDiscountType = activeEv != null ? activeEv.getDiscountType() : p.getDiscountType();
            BigDecimal effectiveDiscountValue = activeEv != null ? activeEv.getDiscountValue() : p.getDiscountValue();
            Instant effectiveStartsAt = activeEv != null ? activeEv.getStartsAt() : p.getPromoStartsAt();
            Instant effectiveEndsAt = activeEv != null ? activeEv.getEndsAt() : p.getPromoEndsAt();
            BigDecimal from = tiers.stream().map(TierDto::unitPrice).min(BigDecimal::compareTo)
                    .orElse(effectivePrice.multiply(BigDecimal.valueOf(p.getUnitsPerBox())));
            var c = p.getCategory();
            return new ProductDto(p.getId(), p.getName(), p.getBrand(),
                    c == null ? null : c.getId(), c == null ? null : c.getName(), c == null ? null : c.getSlug(),
                    p.getDescription(), p.getHowToUse(), List.copyOf(p.getImages()),
                    p.getRetailPrice(), effectiveSale, effectivePrice,
                    effectiveDiscountType, effectiveDiscountValue, effectiveEventName,
                    effectiveStartsAt, effectiveEndsAt,
                    p.isPromotionActive(now), p.promotionStatus(now),
                    p.getUnitsPerBox(), p.getMoq(), p.getStock(), p.getStock() > 0,
                    p.isFeatured(), p.isActive(), tiers, from, p.getCreatedAt(), p.getUpdatedAt());
        }
    }

    public record TierInput(
            @NotNull @Min(1) Integer minBoxes,
            @Min(1) Integer maxBoxes,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitPrice) {
    }

    /** Used by single create/update, bulk create and CSV/Excel import. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductInput(
            @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 100) String brand,
            Long categoryId,
            /* category slug or name, used by imports when categoryId is not given */
            @Size(max = 120) String category,
            @Size(max = 5000) String description,
            @Size(max = 5000) String howToUse,
            @Size(max = 10, message = "At most 10 images") List<@NotBlank @Size(max = 500) String> images,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal retailPrice,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal salePrice,
            @Min(1) Integer unitsPerBox,
            @Min(1) Integer moq,
            @NotNull @Min(0) Integer stock,
            Boolean featured,
            Boolean active,
            @Size(max = 10, message = "At most 10 tiers") List<@Valid TierInput> tiers) {
    }

    public record RowResult(int index, boolean success, Long productId, List<String> errors) {
    }

    public record BulkResult(int total, int saved, int failed, List<RowResult> results) {
    }

    public record ActiveRequest(@NotNull Boolean active) {
    }

    public record PromotionRequest(
            @NotNull @Size(min = 1, max = 500) List<Long> productIds,
            @NotBlank String discountType,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal discountValue,
            @Size(max = 80) String promoEvent,
            Instant promoStartsAt,
            Instant promoEndsAt) {
    }

    public record ClearPromotionRequest(
            @NotNull @Size(min = 1, max = 500) List<Long> productIds) {
    }
}
