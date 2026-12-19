package com.shop.application.order.entity;

public enum SellingMode {
    RETAIL,
    WHOLESALE;

    /** "RTL" / "WHS" as printed on the store card. */
    public String shortCode() {
        return this == RETAIL ? "RTL" : "WHS";
    }

    public String label() {
        return this == RETAIL ? "Retail" : "Wholesale";
    }
}
