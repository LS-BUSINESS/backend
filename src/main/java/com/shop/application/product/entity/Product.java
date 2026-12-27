package com.shop.application.product.entity;

import com.shop.application.category.entity.Category;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "products")
@Getter
@Setter
@NoArgsConstructor
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String brand;

    private String description;

    @Column(name = "how_to_use")
    private String howToUse;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> images = new ArrayList<>();

    @Column(name = "retail_price", nullable = false)
    private BigDecimal retailPrice;

    @Column(name = "sale_price")
    private BigDecimal salePrice;

    @Column(name = "discount_type")
    private String discountType;

    @Column(name = "discount_value")
    private BigDecimal discountValue;

    @Column(name = "promo_event")
    private String promoEvent;

    @Column(name = "promo_starts_at")
    private Instant promoStartsAt;

    @Column(name = "promo_ends_at")
    private Instant promoEndsAt;

    @Column(name = "units_per_box", nullable = false)
    private int unitsPerBox = 1;

    @Column(nullable = false)
    private int moq = 1;

    /** Pieces in stock. */
    @Column(nullable = false)
    private int stock;

    @Column(nullable = false)
    private boolean featured;

    @Column(nullable = false)
    private boolean active = true;

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("minBoxes ASC")
    private List<PriceTier> tiers = new ArrayList<>();

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    @BatchSize(size = 50)
    private List<ProductVariant> variants = new ArrayList<>();

    @ManyToMany(mappedBy = "products", fetch = FetchType.EAGER)
    @BatchSize(size = 50)
    private List<PromotionEvent> promotions = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    /** Best active retail promotion event for this product at {@code now} (lowest valid sale price). */
    public PromotionEvent activePromotionEvent(Instant now) {
        if (promotions == null || promotions.isEmpty() || retailPrice == null) return null;
        PromotionEvent best = null;
        BigDecimal bestPrice = null;
        for (PromotionEvent ev : promotions) {
            if (!ev.isActiveAt(now) || !ev.appliesToRetail()) continue;
            BigDecimal candidate = ev.salePriceFor(retailPrice);
            if (candidate != null && (bestPrice == null || candidate.compareTo(bestPrice) < 0)) {
                bestPrice = candidate;
                best = ev;
            }
        }
        return best;
    }

    /** Best active wholesale promotion event for this product at {@code now} for a given box price. */
    public PromotionEvent activeWholesalePromotionEvent(BigDecimal baseBoxPrice, Instant now) {
        if (promotions == null || promotions.isEmpty() || baseBoxPrice == null) return null;
        PromotionEvent best = null;
        BigDecimal bestPrice = null;
        for (PromotionEvent ev : promotions) {
            if (!ev.isActiveAt(now) || !ev.appliesToWholesale()) continue;
            BigDecimal candidate = ev.salePriceFor(baseBoxPrice);
            if (candidate != null && (bestPrice == null || candidate.compareTo(bestPrice) < 0)) {
                bestPrice = candidate;
                best = ev;
            }
        }
        return best;
    }

    /** Effective wholesale box price after applying the best active wholesale promotion event (if any). */
    public BigDecimal effectiveWholesaleBoxPrice(BigDecimal baseBoxPrice, Instant now) {
        if (baseBoxPrice == null) return null;
        PromotionEvent ev = activeWholesalePromotionEvent(baseBoxPrice, now);
        if (ev == null) return baseBoxPrice;
        BigDecimal discounted = ev.salePriceFor(baseBoxPrice);
        return discounted != null ? discounted : baseBoxPrice;
    }

    private boolean isDirectSaleActive(Instant now) {
        if (salePrice == null || retailPrice == null || salePrice.compareTo(retailPrice) >= 0) {
            return false;
        }
        if (promoStartsAt != null && now.isBefore(promoStartsAt)) {
            return false;
        }
        if (promoEndsAt != null && now.isAfter(promoEndsAt)) {
            return false;
        }
        return true;
    }

    /** Whether the product currently has an active discount/promotion (retail or wholesale). */
    public boolean isPromotionActive(Instant now) {
        if (effectiveSalePrice(now) != null) return true;
        if (promotions != null) {
            for (PromotionEvent ev : promotions) {
                if (ev.isActiveAt(now) && ev.appliesToWholesale()) return true;
            }
        }
        return false;
    }

    /** NONE, SCHEDULED, ACTIVE, or EXPIRED. */
    public String promotionStatus(Instant now) {
        if (isPromotionActive(now)) {
            return "ACTIVE";
        }
        boolean hasScheduled = false;
        boolean hasExpired = false;
        if (promotions != null) {
            for (PromotionEvent ev : promotions) {
                String st = ev.statusAt(now);
                if ("SCHEDULED".equals(st)) hasScheduled = true;
                else if ("EXPIRED".equals(st)) hasExpired = true;
            }
        }
        if (salePrice != null && retailPrice != null && salePrice.compareTo(retailPrice) < 0) {
            if (promoEndsAt != null && now.isAfter(promoEndsAt)) hasExpired = true;
            else if (promoStartsAt != null && now.isBefore(promoStartsAt)) hasScheduled = true;
        }
        if (hasScheduled) return "SCHEDULED";
        if (hasExpired) return "EXPIRED";
        return "NONE";
    }

    /** Active sale price right now, or null if no discount / scheduled / expired. */
    public BigDecimal effectiveSalePrice(Instant now) {
        BigDecimal best = isDirectSaleActive(now) ? salePrice : null;
        PromotionEvent ev = activePromotionEvent(now);
        if (ev != null) {
            BigDecimal evPrice = ev.salePriceFor(retailPrice);
            if (evPrice != null && (best == null || evPrice.compareTo(best) < 0)) {
                best = evPrice;
            }
        }
        return best;
    }

    /** Active promotion event name right now (prefers winning promotion event over direct promoEvent). */
    public String effectivePromoEvent(Instant now) {
        PromotionEvent ev = activePromotionEvent(now);
        BigDecimal direct = isDirectSaleActive(now) ? salePrice : null;
        if (ev != null) {
            BigDecimal evPrice = ev.salePriceFor(retailPrice);
            if (evPrice != null && (direct == null || evPrice.compareTo(direct) <= 0)) {
                return ev.getName();
            }
        }
        return isDirectSaleActive(now) ? promoEvent : null;
    }

    /** Retail price actually charged per piece. */
    public BigDecimal effectiveRetailPrice() {
        BigDecimal activeSale = effectiveSalePrice(Instant.now());
        return activeSale != null ? activeSale : retailPrice;
    }

    public void replaceTiers(List<PriceTier> newTiers) {
        tiers.clear();
        for (PriceTier t : newTiers) {
            t.setProduct(this);
            tiers.add(t);
        }
    }

    public boolean hasVariants() {
        return variants != null && !variants.isEmpty();
    }

    public void replaceVariants(List<ProductVariant> newVariants) {
        variants.clear();
        for (ProductVariant v : newVariants) {
            v.setProduct(this);
            variants.add(v);
        }
    }

    /** Effective retail price for a variant (uses variant's retailPrice if set, else product's effective retail price). */
    public BigDecimal effectiveRetailPriceFor(ProductVariant variant) {
        if (variant == null || variant.getRetailPrice() == null) {
            return effectiveRetailPrice();
        }
        Instant now = Instant.now();
        BigDecimal base = variant.getRetailPrice();
        PromotionEvent ev = activePromotionEvent(now);
        if (ev != null) {
            BigDecimal evPrice = ev.salePriceFor(base);
            if (evPrice != null && evPrice.compareTo(base) < 0) {
                return evPrice;
            }
        }
        return base;
    }
}
