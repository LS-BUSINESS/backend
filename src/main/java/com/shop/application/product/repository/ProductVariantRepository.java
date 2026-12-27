package com.shop.application.product.repository;

import com.shop.application.product.entity.ProductVariant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ProductVariantRepository extends JpaRepository<ProductVariant, Long> {

    /** Atomically reserves stock for a specific variant; returns 0 when not enough stock is left. */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE product_variants SET stock = stock - :units WHERE id = :id AND stock >= :units",
            nativeQuery = true)
    int reserveStock(long id, int units);

    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE product_variants SET stock = stock + :units WHERE id = :id",
            nativeQuery = true)
    int releaseStock(long id, int units);
}
