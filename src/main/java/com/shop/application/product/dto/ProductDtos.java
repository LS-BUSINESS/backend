package com.shop.application.product.dto;

import com.shop.application.product.entity.PriceTier;
import com.shop.application.product.entity.Product;
import com.shop.application.product.entity.ProductVariant;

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

    public record TierDto(int minBoxes, Integer maxBoxes, BigDecimal unitPrice, BigDecimal originalUnitPrice) {
        public TierDto(int minBoxes, Integer maxBoxes, BigDecimal unitPrice) {
            this(minBoxes, maxBoxes, unitPrice, null);
        }
    }

    public record VariantDto(
            long id,
            String name,
            String size,
            BigDecimal retailPrice,
            BigDecimal price,
            int stock,
            boolean inStock) {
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
            String wholesalePromoEvent,
            Integer wholesaleDiscountPct,
            int unitsPerBox,
            int moq,
            int stock,
            boolean inStock,
            boolean featured,
            boolean active,
            List<TierDto> tiers,
            List<VariantDto> variants,
            /* lowest wholesale price per box */
            BigDecimal wholesaleFromPrice,
            Instant createdAt,
            Instant updatedAt) {

        public static ProductDto of(Product p) {
            Instant now = Instant.now();
            List<TierDto> tiers = p.getTiers().stream()
                    .sorted(Comparator.comparingInt(PriceTier::getMinBoxes))
                    .map(t -> {
                        BigDecimal base = t.getUnitPrice();
                        BigDecimal eff = p.effectiveWholesaleBoxPrice(base, now);
                        boolean discounted = eff != null && base != null && eff.compareTo(base) < 0;
                        return new TierDto(t.getMinBoxes(), t.getMaxBoxes(), discounted ? eff : base,
                                discounted ? base : null);
                    })
                    .toList();
            BigDecimal effectiveSale = p.effectiveSalePrice(now);
            BigDecimal effectivePrice = effectiveSale != null ? effectiveSale : p.getRetailPrice();
            var activeEv = p.activePromotionEvent(now);
            BigDecimal refBox = p.getTiers().stream().map(PriceTier::getUnitPrice).min(BigDecimal::compareTo)
                    .orElse(p.getRetailPrice().multiply(BigDecimal.valueOf(p.getUnitsPerBox())));
            var activeWholesaleEv = p.activeWholesalePromotionEvent(refBox, now);
            String wholesalePromoEvent = activeWholesaleEv != null ? activeWholesaleEv.getName() : null;
            Integer wholesaleDiscountPct = null;
            if (activeWholesaleEv != null && refBox != null && refBox.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal disc = activeWholesaleEv.salePriceFor(refBox);
                if (disc != null && disc.compareTo(refBox) < 0) {
                    wholesaleDiscountPct = BigDecimal.ONE.subtract(
                                    disc.divide(refBox, 4, java.math.RoundingMode.HALF_UP))
                            .multiply(new BigDecimal("100"))
                            .setScale(0, java.math.RoundingMode.HALF_UP)
                            .intValue();
                }
            }
            String effectiveEventName = p.effectivePromoEvent(now);
            String effectiveDiscountType = activeEv != null ? activeEv.getDiscountType() : p.getDiscountType();
            BigDecimal effectiveDiscountValue = activeEv != null ? activeEv.getDiscountValue() : p.getDiscountValue();
            Instant effectiveStartsAt = activeEv != null ? activeEv.getStartsAt() : p.getPromoStartsAt();
            Instant effectiveEndsAt = activeEv != null ? activeEv.getEndsAt() : p.getPromoEndsAt();
            BigDecimal from = tiers.stream().map(TierDto::unitPrice).min(BigDecimal::compareTo)
                    .orElse(p.effectiveWholesaleBoxPrice(
                            effectivePrice.multiply(BigDecimal.valueOf(p.getUnitsPerBox())), now));
            List<VariantDto> variants = p.getVariants() == null ? List.of() : p.getVariants().stream()
                    .sorted(Comparator.comparingInt(ProductVariant::getSortOrder)
                            .thenComparing(v -> v.getId() == null ? 0L : v.getId()))
                    .map(v -> new VariantDto(
                            v.getId() == null ? 0L : v.getId(),
                            v.getName(),
                            v.getSize(),
                            v.getRetailPrice(),
                            p.effectiveRetailPriceFor(v),
                            v.getStock(),
                            v.getStock() > 0))
                    .toList();
            var c = p.getCategory();
            return new ProductDto(p.getId(), p.getName(), p.getBrand(),
                    c == null ? null : c.getId(), c == null ? null : c.getName(), c == null ? null : c.getSlug(),
                    p.getDescription(), p.getHowToUse(), List.copyOf(p.getImages()),
                    p.getRetailPrice(), effectiveSale, effectivePrice,
                    effectiveDiscountType, effectiveDiscountValue, effectiveEventName,
                    effectiveStartsAt, effectiveEndsAt,
                    p.isPromotionActive(now), p.promotionStatus(now),
                    wholesalePromoEvent, wholesaleDiscountPct,
                    p.getUnitsPerBox(), p.getMoq(), p.getStock(), p.getStock() > 0,
                    p.isFeatured(), p.isActive(), tiers, variants, from, p.getCreatedAt(), p.getUpdatedAt());
        }
    }

    public record TierInput(
            @NotNull @Min(1) Integer minBoxes,
            @Min(1) Integer maxBoxes,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitPrice) {
    }

    public record VariantInput(
            Long id,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 60) String size,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal retailPrice,
            @NotNull @Min(0) Integer stock) {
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
            @Size(max = 10, message = "At most 10 tiers") List<@Valid TierInput> tiers,
            @Size(max = 50, message = "At most 50 variants") List<@Valid VariantInput> variants) {

        /** Backwards-compatible constructor for callers/imports without variants. */
        public ProductInput(String name, String brand, Long categoryId, String category, String description,
                            String howToUse, List<String> images, BigDecimal retailPrice, BigDecimal salePrice,
                            Integer unitsPerBox, Integer moq, Integer stock, Boolean featured, Boolean active,
                            List<TierInput> tiers) {
            this(name, brand, categoryId, category, description, howToUse, images, retailPrice, salePrice,
                    unitsPerBox, moq, stock, featured, active, tiers, null);
        }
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

    public record WholesaleTierRule(
            @NotNull @Min(1) Integer minBoxes,
            @Min(1) Integer maxBoxes,
            @NotBlank String pricingType,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal value) {
    }

    public record BulkWholesaleTiersRequest(
            @NotNull @Size(min = 1, max = 500) List<Long> productIds,
            @NotNull @Size(min = 1, max = 10) List<@Valid WholesaleTierRule> tiers) {
    }
}
