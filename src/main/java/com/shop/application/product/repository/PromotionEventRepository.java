package com.shop.application.product.repository;

import com.shop.application.product.entity.PromotionEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface PromotionEventRepository extends JpaRepository<PromotionEvent, Long> {

    @Query("select distinct e from PromotionEvent e left join fetch e.products order by e.createdAt desc")
    List<PromotionEvent> findAllWithProductsOrderByCreatedAtDesc();

    @Query("select e from PromotionEvent e left join fetch e.products where e.id = :id")
    Optional<PromotionEvent> findByIdWithProducts(long id);
}
