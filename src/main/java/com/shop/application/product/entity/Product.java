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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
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

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    /** Retail price actually charged per piece. */
    public BigDecimal effectiveRetailPrice() {
        return salePrice != null ? salePrice : retailPrice;
    }

    public void replaceTiers(List<PriceTier> newTiers) {
        tiers.clear();
        for (PriceTier t : newTiers) {
            t.setProduct(this);
            tiers.add(t);
        }
    }
}
