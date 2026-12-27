package com.shop.application.order.dto;

import com.shop.application.order.entity.SellingMode;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class PricingDtos {

    private PricingDtos() {
    }

    public record CartItemRequest(@NotNull Long productId, Long variantId, @NotNull @Min(1) @Max(100000) Integer qty) {
        public CartItemRequest(Long productId, Integer qty) {
            this(productId, null, qty);
        }
    }

    public record PriceCheckRequest(
            @NotNull SellingMode mode,
            @NotEmpty @Size(max = 100) List<@Valid CartItemRequest> items) {
    }

    /** Error with a stable code so the frontend can translate it; params fill the message. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record PriceError(String code, String message, Map<String, Object> params) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NextTier(int minBoxes, BigDecimal unitPrice) {
    }

    public record PricedLine(
            long productId,
            Long variantId,
            String variantName,
            String name,
            String brand,
            String image,
            int qty,
            /* "pc" for retail, "box" for wholesale */
            String unit,
            int unitsPerBox,
            int moq,
            int stock,
            /* price per unit before discount (retail price / base box price) */
            BigDecimal baseUnitPrice,
            BigDecimal unitPrice,
            BigDecimal lineSubtotal,
            BigDecimal lineDiscount,
            BigDecimal lineTotal,
            int stockUnits,
            String tierLabel,
            NextTier nextTier,
            List<PriceError> errors) {
    }

    public record CartQuote(
            SellingMode mode,
            List<PricedLine> items,
            int itemCount,
            BigDecimal subtotal,
            BigDecimal discount,
            BigDecimal total,
            BigDecimal minimumOrderTotal,
            List<PriceError> errors,
            boolean valid) {
    }
}
