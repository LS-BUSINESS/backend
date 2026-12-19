package com.shop.application.product.repository;

import com.shop.application.product.entity.Product;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {

    @Query("select distinct p.brand from Product p where p.active = true order by p.brand")
    List<String> findActiveBrands();

    @Query("select p from Product p left join fetch p.category where p.id in :ids")
    List<Product> findAllWithCategoryByIdIn(Collection<Long> ids);

    /** Atomically reserves stock; returns 0 when not enough stock is left. */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE products SET stock = stock - :units, updated_at = now() "
            + "WHERE id = :id AND stock >= :units", nativeQuery = true)
    int reserveStock(long id, int units);

    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE products SET stock = stock + :units, updated_at = now() WHERE id = :id",
            nativeQuery = true)
    int releaseStock(long id, int units);
}
