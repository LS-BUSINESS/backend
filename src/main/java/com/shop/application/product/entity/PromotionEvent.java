package com.shop.application.product.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "promotion_events")
@Getter
@Setter
@NoArgsConstructor
public class PromotionEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    /** PERCENT or PRICE */
    @Column(name = "discount_type", nullable = false, length = 16)
    private String discountType;

    @Column(name = "discount_value", nullable = false)
    private BigDecimal discountValue;

    @Column(name = "starts_at")
    private Instant startsAt;

    @Column(name = "ends_at")
    private Instant endsAt;

    @Column(nullable = false)
    private boolean enabled = true;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "promotion_event_products",
            joinColumns = @JoinColumn(name = "promotion_id"),
            inverseJoinColumns = @JoinColumn(name = "product_id")
    )
    private List<Product> products = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public boolean isActiveAt(Instant now) {
        if (!enabled) return false;
        if (startsAt != null && now.isBefore(startsAt)) return false;
        if (endsAt != null && now.isAfter(endsAt)) return false;
        return true;
    }

    /** DISABLED, EXPIRED, SCHEDULED, or ACTIVE. */
    public String statusAt(Instant now) {
        if (!enabled) return "DISABLED";
        if (endsAt != null && now.isAfter(endsAt)) return "EXPIRED";
        if (startsAt != null && now.isBefore(startsAt)) return "SCHEDULED";
        return "ACTIVE";
    }

    /** Computes the sale price for a given retail price, or null if not lower than retail. */
    public BigDecimal salePriceFor(BigDecimal retailPrice) {
        if (retailPrice == null || discountValue == null) return null;
        BigDecimal computed;
        if ("PERCENT".equalsIgnoreCase(discountType)) {
            if (discountValue.compareTo(BigDecimal.ZERO) <= 0
                    || discountValue.compareTo(new BigDecimal("100")) >= 0) {
                return null;
            }
            BigDecimal factor = BigDecimal.ONE.subtract(
                    discountValue.divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP));
            computed = retailPrice.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        } else {
            computed = discountValue.setScale(2, RoundingMode.HALF_UP);
        }
        return computed.compareTo(BigDecimal.ZERO) >= 0 && computed.compareTo(retailPrice) < 0
                ? computed
                : null;
    }
}
