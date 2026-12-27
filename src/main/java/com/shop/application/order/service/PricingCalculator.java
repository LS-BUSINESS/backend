package com.shop.application.order.service;

import com.shop.application.order.dto.PricingDtos;
import com.shop.application.order.dto.PricingDtos.CartQuote;
import com.shop.application.order.dto.PricingDtos.NextTier;
import com.shop.application.order.dto.PricingDtos.PriceError;
import com.shop.application.order.dto.PricingDtos.PricedLine;
import com.shop.application.order.entity.SellingMode;
import com.shop.application.product.entity.PriceTier;
import com.shop.application.product.entity.Product;
import com.shop.application.product.entity.ProductVariant;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure pricing rules (no I/O) — the single source of truth for prices, variants, tiers, MOQ and minimum order.
 */
public final class PricingCalculator {

    private PricingCalculator() {
    }

    public record LineKey(long productId, Long variantId) {
    }

    public static PricedLine priceLine(Product p, SellingMode mode, int qty) {
        return priceLine(p, null, mode, qty);
    }

    public static PricedLine priceLine(Product p, ProductVariant variant, SellingMode mode, int qty) {
        List<PriceError> errors = new ArrayList<>();
        String image = p.getImages() == null || p.getImages().isEmpty() ? null : p.getImages().get(0);
        String label = variant != null ? p.getName() + " (" + variant.displayName() + ")" : p.getName();
        int availableStock = variant != null ? variant.getStock() : p.getStock();

        if (!p.isActive()) {
            errors.add(err("UNAVAILABLE", label + " is no longer available", Map.of()));
        }
        if (p.hasVariants() && variant == null) {
            errors.add(err("VARIANT_REQUIRED", "Please select a variant for " + p.getName(), Map.of()));
        }
        if (qty < 1) {
            errors.add(err("INVALID_QTY", "Quantity must be at least 1", Map.of()));
            qty = 1;
        }

        BigDecimal base;
        BigDecimal unit;
        int stockUnits;
        String tierLabel = null;
        NextTier nextTier = null;

        if (mode == SellingMode.RETAIL) {
            BigDecimal baseRetail = (variant != null && variant.getRetailPrice() != null)
                    ? variant.getRetailPrice() : p.getRetailPrice();
            base = money(baseRetail);
            unit = money(p.effectiveRetailPriceFor(variant));
            stockUnits = qty;
            if (availableStock < stockUnits) {
                errors.add(err("OUT_OF_STOCK", "Only " + availableStock + " left for " + label,
                        Map.of("available", availableStock)));
            }
        } else {
            java.time.Instant now = java.time.Instant.now();
            List<PriceTier> tiers = p.getTiers().stream()
                    .sorted(Comparator.comparingInt(PriceTier::getMinBoxes)).toList();
            BigDecimal effRetail = p.effectiveRetailPriceFor(variant);
            BigDecimal fallbackBase = money(effRetail.multiply(BigDecimal.valueOf(p.getUnitsPerBox())));
            base = tiers.isEmpty() ? fallbackBase : money(tiers.get(0).getUnitPrice());
            unit = money(p.effectiveWholesaleBoxPrice(base, now));
            final int boxes = qty;
            PriceTier match = tiers.stream().filter(t -> t.matches(boxes)).findFirst().orElse(null);
            if (match == null && !tiers.isEmpty() && qty > tiers.get(tiers.size() - 1).getMinBoxes()) {
                match = tiers.get(tiers.size() - 1);
            }
            if (match != null) {
                unit = money(p.effectiveWholesaleBoxPrice(match.getUnitPrice(), now));
                tierLabel = match.getMaxBoxes() == null
                        ? match.getMinBoxes() + "+ boxes"
                        : match.getMinBoxes() + "–" + match.getMaxBoxes() + " boxes";
            }
            PriceTier next = tiers.stream().filter(t -> t.getMinBoxes() > boxes).findFirst().orElse(null);
            if (next != null) {
                BigDecimal nextEff = money(p.effectiveWholesaleBoxPrice(next.getUnitPrice(), now));
                if (nextEff.compareTo(unit) < 0) {
                    nextTier = new NextTier(next.getMinBoxes(), nextEff);
                }
            }
            stockUnits = Math.multiplyExact(qty, p.getUnitsPerBox());
            if (qty < p.getMoq()) {
                errors.add(err("BELOW_MOQ", "Minimum order for " + label + " is " + p.getMoq() + " boxes",
                        Map.of("moq", p.getMoq())));
            }
            if (availableStock < stockUnits) {
                int boxesLeft = availableStock / Math.max(1, p.getUnitsPerBox());
                errors.add(err("OUT_OF_STOCK", "Only " + boxesLeft + " boxes left for " + label,
                        Map.of("available", boxesLeft)));
            }
        }

        BigDecimal q = BigDecimal.valueOf(qty);
        BigDecimal subtotal = money(base.multiply(q));
        BigDecimal total = money(unit.multiply(q));
        BigDecimal discount = subtotal.subtract(total).max(BigDecimal.ZERO);
        if (total.compareTo(subtotal) > 0) {
            subtotal = total;
        }
        return new PricedLine(
                p.getId(),
                variant == null ? null : variant.getId(),
                variant == null ? null : variant.displayName(),
                p.getName(), p.getBrand(), image, qty,
                mode == SellingMode.RETAIL ? "pc" : "box", p.getUnitsPerBox(), p.getMoq(), availableStock,
                base, unit, subtotal, discount, total, stockUnits, tierLabel, nextTier, List.copyOf(errors));
    }

    /** Backwards-compatible overload without variants. */
    public static CartQuote quote(SellingMode mode, Map<Long, Integer> requested, Map<Long, Product> products,
                                  BigDecimal wholesaleMinimum) {
        Map<LineKey, Integer> keyed = new LinkedHashMap<>();
        requested.forEach((pid, q) -> keyed.put(new LineKey(pid, null), q));
        return quoteLines(mode, keyed, products, wholesaleMinimum);
    }

    /**
     * Prices a whole cart with optional variant IDs. Duplicate (productId, variantId) lines are merged.
     */
    public static CartQuote quoteLines(SellingMode mode, Map<LineKey, Integer> requested, Map<Long, Product> products,
                                       BigDecimal wholesaleMinimum) {
        List<PricedLine> lines = new ArrayList<>();
        List<PriceError> orderErrors = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal discount = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        int itemCount = 0;
        boolean linesValid = true;

        if (requested.isEmpty()) {
            orderErrors.add(err("EMPTY_CART", "Your cart is empty", Map.of()));
        }
        for (var entry : requested.entrySet()) {
            LineKey key = entry.getKey();
            Product p = products.get(key.productId());
            if (p == null) {
                orderErrors.add(err("NOT_FOUND", "A product in your cart no longer exists",
                        Map.of("productId", key.productId())));
                linesValid = false;
                continue;
            }
            ProductVariant variant = null;
            if (key.variantId() != null) {
                variant = p.getVariants() == null ? null : p.getVariants().stream()
                        .filter(v -> Objects.equals(v.getId(), key.variantId()))
                        .findFirst()
                        .orElse(null);
                if (variant == null) {
                    orderErrors.add(err("NOT_FOUND", "The selected variant for " + p.getName() + " no longer exists",
                            Map.of("productId", key.productId(), "variantId", key.variantId())));
                    linesValid = false;
                    continue;
                }
            }
            PricedLine line = priceLine(p, variant, mode, entry.getValue());
            lines.add(line);
            if (!line.errors().isEmpty()) linesValid = false;
            subtotal = subtotal.add(line.lineSubtotal());
            discount = discount.add(line.lineDiscount());
            total = total.add(line.lineTotal());
            itemCount += line.qty();
        }

        BigDecimal minimum = mode == SellingMode.WHOLESALE && wholesaleMinimum != null
                ? money(wholesaleMinimum) : BigDecimal.ZERO.setScale(2);
        if (mode == SellingMode.WHOLESALE && !requested.isEmpty() && total.compareTo(minimum) < 0) {
            orderErrors.add(err("MIN_ORDER_NOT_MET", "Wholesale minimum order is $" + minimum.toPlainString(),
                    Map.of("minimum", minimum, "shortBy", minimum.subtract(total))));
        }
        boolean valid = linesValid && orderErrors.isEmpty();
        return new CartQuote(mode, lines, itemCount, money(subtotal), money(discount), money(total), minimum,
                List.copyOf(orderErrors), valid);
    }

    /** Merges duplicate product ids, keeping first-seen order (legacy helper). */
    public static Map<Long, Integer> merge(List<PricingDtos.CartItemRequest> items) {
        Map<Long, Integer> merged = new LinkedHashMap<>();
        for (var i : items) {
            if (i == null || i.productId() == null || i.qty() == null) continue;
            merged.merge(i.productId(), i.qty(), Integer::sum);
        }
        return merged;
    }

    /** Merges duplicate (productId, variantId) pairs, keeping first-seen order. */
    public static Map<LineKey, Integer> mergeLines(List<PricingDtos.CartItemRequest> items) {
        Map<LineKey, Integer> merged = new LinkedHashMap<>();
        for (var i : items) {
            if (i == null || i.productId() == null || i.qty() == null) continue;
            merged.merge(new LineKey(i.productId(), i.variantId()), i.qty(), Integer::sum);
        }
        return merged;
    }

    static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static PriceError err(String code, String message, Map<String, Object> params) {
        return new PriceError(code, message, params);
    }
}
