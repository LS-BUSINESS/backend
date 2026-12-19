package com.shop.application.category.repository;

import com.shop.application.category.entity.Category;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface CategoryRepository extends JpaRepository<Category, Long> {

    List<Category> findAllByOrderBySortOrderAscNameAsc();

    Optional<Category> findBySlug(String slug);

    Optional<Category> findFirstByNameIgnoreCase(String name);

    boolean existsBySlugAndIdNot(String slug, Long id);

    boolean existsBySlug(String slug);

    @Query(value = """
            SELECT c.id AS id, COUNT(p.id) AS cnt
            FROM categories c LEFT JOIN products p ON p.category_id = c.id AND p.active
            GROUP BY c.id
            """, nativeQuery = true)
    List<Object[]> countActiveProducts();
}
