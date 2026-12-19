package com.shop.application.order.service;

import com.shop.application.order.dto.PricingDtos;
import com.shop.application.order.entity.SellingMode;

import com.shop.application.order.dto.PricingDtos.CartItemRequest;
import com.shop.application.order.dto.PricingDtos.CartQuote;
import com.shop.application.order.dto.PricingDtos.PricedLine;
import com.shop.application.product.entity.PriceTier;
import com.shop.application.product.entity.Product;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PricingCalculatorTest {

    private static final BigDecimal WHOLESALE_MIN = new BigDecimal("300");

    private static Product product(long id, String retail, String sale, int unitsPerBox, int moq, int stock) {
        Product p = new Product();
        p.setId(id);
        p.setName("Product " + id);
        p.setBrand("Brand");
        p.setRetailPrice(new BigDecimal(retail));
        p.setSalePrice(sale == null ? null : new BigDecimal(sale));
        p.setUnitsPerBox(unitsPerBox);
        p.setMoq(moq);
        p.setStock(stock);
        p.setActive(true);
        p.replaceTiers(List.of(
                new PriceTier(1, 4, new BigDecimal("288.00")),
                new PriceTier(5, 9, new BigDecimal("276.00")),
                new PriceTier(10, null, new BigDecimal("264.00"))));
        return p;
    }

    private static List<String> codes(PricedLine line) {
        return line.errors().stream().map(PricingDtos.PriceError::code).toList();
    }

    @Test
    void retailUsesSalePriceAndReportsDiscount() {
        PricedLine line = PricingCalculator.priceLine(product(1, "18.00", "15.90", 24, 2, 100), SellingMode.RETAIL, 3);
        assertThat(line.unitPrice()).isEqualByComparingTo("15.90");
        assertThat(line.baseUnitPrice()).isEqualByComparingTo("18.00");
        assertThat(line.lineSubtotal()).isEqualByComparingTo("54.00");
        assertThat(line.lineTotal()).isEqualByComparingTo("47.70");
        assertThat(line.lineDiscount()).isEqualByComparingTo("6.30");
        assertThat(line.stockUnits()).isEqualTo(3);
        assertThat(line.unit()).isEqualTo("pc");
        assertThat(line.errors()).isEmpty();
    }

    @Test
    void retailWithoutSalePriceHasNoDiscountAndIgnoresMoq() {
        PricedLine line = PricingCalculator.priceLine(product(1, "14.00", null, 30, 5, 100), SellingMode.RETAIL, 1);
        assertThat(line.unitPrice()).isEqualByComparingTo("14.00");
        assertThat(line.lineDiscount()).isEqualByComparingTo("0.00");
        assertThat(line.errors()).isEmpty();
    }

    @Test
    void retailOutOfStock() {
        PricedLine line = PricingCalculator.priceLine(product(1, "10.00", null, 10, 1, 2), SellingMode.RETAIL, 3);
        assertThat(codes(line)).containsExactly("OUT_OF_STOCK");
    }

    @Test
    void wholesalePicksMatchingTier() {
        Product p = product(1, "18.00", "15.90", 24, 2, 10_000);
        assertThat(PricingCalculator.priceLine(p, SellingMode.WHOLESALE, 2).unitPrice()).isEqualByComparingTo("288.00");
        assertThat(PricingCalculator.priceLine(p, SellingMode.WHOLESALE, 5).unitPrice()).isEqualByComparingTo("276.00");
        assertThat(PricingCalculator.priceLine(p, SellingMode.WHOLESALE, 9).unitPrice()).isEqualByComparingTo("276.00");
        PricedLine big = PricingCalculator.priceLine(p, SellingMode.WHOLESALE, 12);
        assertThat(big.unitPrice()).isEqualByComparingTo("264.00");
        assertThat(big.tierLabel()).isEqualTo("10+ boxes");
        assertThat(big.lineDiscount()).isEqualByComparingTo("288.00"); // (288-264) x 12
        assertThat(big.stockUnits()).isEqualTo(12 * 24);
        assertThat(big.unit()).isEqualTo("box");
    }

    @Test
    void wholesaleSuggestsNextCheaperTier() {
        PricedLine line = PricingCalculator.priceLine(product(1, "18.00", null, 24, 1, 10_000), SellingMode.WHOLESALE, 3);
        assertThat(line.nextTier()).isNotNull();
        assertThat(line.nextTier().minBoxes()).isEqualTo(5);
        assertThat(line.nextTier().unitPrice()).isEqualByComparingTo("276.00");
    }

    @Test
    void wholesaleBelowMoqIsAnError() {
        PricedLine line = PricingCalculator.priceLine(product(1, "18.00", null, 24, 3, 10_000), SellingMode.WHOLESALE, 2);
        assertThat(codes(line)).containsExactly("BELOW_MOQ");
        assertThat(line.errors().get(0).params()).containsEntry("moq", 3);
    }

    @Test
    void wholesaleStockIsCheckedInPieces() {
        // 2 boxes x 24 = 48 pieces needed, only 40 in stock
        PricedLine line = PricingCalculator.priceLine(product(1, "18.00", null, 24, 1, 40), SellingMode.WHOLESALE, 2);
        assertThat(codes(line)).containsExactly("OUT_OF_STOCK");
        assertThat(line.errors().get(0).params()).containsEntry("available", 1);
    }

    @Test
    void wholesaleWithoutTiersFallsBackToRetailTimesUnits() {
        Product p = product(1, "10.00", "9.00", 12, 1, 1000);
        p.replaceTiers(List.of());
        PricedLine line = PricingCalculator.priceLine(p, SellingMode.WHOLESALE, 2);
        assertThat(line.unitPrice()).isEqualByComparingTo("108.00");
        assertThat(line.lineTotal()).isEqualByComparingTo("216.00");
    }

    @Test
    void wholesaleMinimumOrderTotalIsEnforced() {
        Product p = product(1, "18.00", null, 24, 1, 10_000);
        CartQuote quote = PricingCalculator.quote(SellingMode.WHOLESALE, Map.of(1L, 1), Map.of(1L, p),
                new BigDecimal("500"));
        assertThat(quote.valid()).isFalse();
        assertThat(quote.errors()).extracting(PricingDtos.PriceError::code).containsExactly("MIN_ORDER_NOT_MET");
        assertThat(quote.minimumOrderTotal()).isEqualByComparingTo("500.00");

        CartQuote ok = PricingCalculator.quote(SellingMode.WHOLESALE, Map.of(1L, 2), Map.of(1L, p),
                new BigDecimal("500"));
        assertThat(ok.valid()).isTrue();
        assertThat(ok.total()).isEqualByComparingTo("576.00");
    }

    @Test
    void retailHasNoMinimumOrder() {
        Product p = product(1, "5.00", null, 10, 1, 100);
        CartQuote quote = PricingCalculator.quote(SellingMode.RETAIL, Map.of(1L, 1), Map.of(1L, p), WHOLESALE_MIN);
        assertThat(quote.valid()).isTrue();
        assertThat(quote.minimumOrderTotal()).isEqualByComparingTo("0.00");
        assertThat(quote.total()).isEqualByComparingTo("5.00");
    }

    @Test
    void quoteSumsLinesAndFlagsMissingOrInactiveProducts() {
        Product a = product(1, "18.00", "15.90", 24, 1, 100);
        Product b = product(2, "10.00", null, 24, 1, 100);
        b.setActive(false);
        Map<Long, Integer> requested = new LinkedHashMap<>();
        requested.put(1L, 2);
        requested.put(2L, 1);
        requested.put(99L, 1);
        CartQuote quote = PricingCalculator.quote(SellingMode.RETAIL, requested, Map.of(1L, a, 2L, b), WHOLESALE_MIN);
        assertThat(quote.valid()).isFalse();
        assertThat(quote.items()).hasSize(2);
        assertThat(quote.items().get(1).errors()).extracting(PricingDtos.PriceError::code).contains("UNAVAILABLE");
        assertThat(quote.errors()).extracting(PricingDtos.PriceError::code).containsExactly("NOT_FOUND");
        assertThat(quote.subtotal()).isEqualByComparingTo("46.00");
        assertThat(quote.total()).isEqualByComparingTo("41.80");
        assertThat(quote.discount()).isEqualByComparingTo("4.20");
        assertThat(quote.itemCount()).isEqualTo(3);
    }

    @Test
    void emptyCartIsInvalid() {
        CartQuote quote = PricingCalculator.quote(SellingMode.RETAIL, Map.of(), Map.of(), WHOLESALE_MIN);
        assertThat(quote.valid()).isFalse();
        assertThat(quote.errors()).extracting(PricingDtos.PriceError::code).containsExactly("EMPTY_CART");
    }

    @Test
    void duplicateItemsAreMerged() {
        Map<Long, Integer> merged = PricingCalculator.merge(List.of(
                new CartItemRequest(1L, 2), new CartItemRequest(2L, 1), new CartItemRequest(1L, 3)));
        assertThat(merged).containsExactly(Map.entry(1L, 5), Map.entry(2L, 1));
    }
}
