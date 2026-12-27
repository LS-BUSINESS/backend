package com.shop.application.product.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Entity
@Table(name = "product_variants")
@Getter
@Setter
@NoArgsConstructor
public class ProductVariant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false, length = 120)
    private String name;

    /** Optional size/volume paired with this variant (e.g. "100ml", "150ml"). */
    @Column(length = 60)
    private String size;

    /** Optional price override. When null, inherits the parent product's retail/sale price. */
    @Column(name = "retail_price")
    private BigDecimal retailPrice;

    @Column(nullable = false)
    private int stock;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    public ProductVariant(String name, String size, BigDecimal retailPrice, int stock, int sortOrder) {
        this.name = name;
        this.size = size;
        this.retailPrice = retailPrice;
        this.stock = stock;
        this.sortOrder = sortOrder;
    }

    public String displayName() {
        return size != null && !size.isBlank() ? name + " · " + size : name;
    }
}
