package com.shop.application.banner.repository;

import com.shop.application.banner.entity.Banner;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

public interface BannerRepository extends JpaRepository<Banner, Long> {

    List<Banner> findAllByOrderBySortOrderAscIdAsc();

    @Query("""
            select b from Banner b
            where b.active = true
              and (b.mode = 'ALL' or b.mode = :mode)
              and (b.startsAt is null or b.startsAt <= :now)
              and (b.endsAt is null or b.endsAt > :now)
            order by b.sortOrder asc, b.id asc
            """)
    List<Banner> findVisible(String mode, Instant now);
}
