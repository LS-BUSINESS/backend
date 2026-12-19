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

/** Wholesale price per BOX for orders of min_boxes..max_boxes boxes (max null = unlimited). */
@Entity
@Table(name = "price_tiers")
@Getter
@Setter
@NoArgsConstructor
public class PriceTier {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(name = "min_boxes", nullable = false)
    private int minBoxes;

    @Column(name = "max_boxes")
    private Integer maxBoxes;

    @Column(name = "unit_price", nullable = false)
    private BigDecimal unitPrice;

    public PriceTier(int minBoxes, Integer maxBoxes, BigDecimal unitPrice) {
        this.minBoxes = minBoxes;
        this.maxBoxes = maxBoxes;
        this.unitPrice = unitPrice;
    }

    public boolean matches(int boxes) {
        return boxes >= minBoxes && (maxBoxes == null || boxes <= maxBoxes);
    }
}
