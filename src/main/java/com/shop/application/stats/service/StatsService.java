package com.shop.application.stats.service;

import com.shop.common.ApiException;
import com.shop.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Financial statistics, computed entirely in PostgreSQL (FILTER / GROUP BY / generate_series).
 * Dates are calendar days in the shop time zone (Asia/Phnom_Penh); "to" is inclusive.
 */
@Service
@RequiredArgsConstructor
public class StatsService {

    private static final String PAID = "('SUCCESS','COMPLETED')";

    private final NamedParameterJdbcTemplate jdbc;
    private final AppProperties props;

    public record Summary(
            long totalOrders,
            long successfulCount,
            BigDecimal successfulRevenue,
            long abandonedCount,
            BigDecimal abandonedValue,
            long awaitingCount,
            BigDecimal awaitingValue,
            long pendingCount,
            BigDecimal pendingValue,
            long cancelledCount,
            BigDecimal conversionRate,
            BigDecimal averageOrderValue,
            BigDecimal retailRevenue,
            BigDecimal wholesaleRevenue,
            long retailCount,
            long wholesaleCount) {
    }

    public record DailyPoint(LocalDate date, long successCount, BigDecimal revenue, long abandonedCount,
                             BigDecimal abandonedValue, long awaitingCount, long pendingCount, long cancelledCount) {
    }

    public record TopProduct(Long productId, String name, String imageUrl, long qty, long units, BigDecimal revenue) {
    }

    public record Stats(LocalDate from, LocalDate to, Summary summary, List<DailyPoint> daily,
                        List<TopProduct> topProducts) {
    }

    @Transactional(readOnly = true)
    public Stats stats(LocalDate from, LocalDate to) {
        return new Stats(from, to, summary(from, to), daily(from, to), topProducts(from, to));
    }

    @Transactional(readOnly = true)
    public Summary summary(LocalDate from, LocalDate to) {
        String sql = """
                SELECT
                  COUNT(*)                                                              AS total_orders,
                  COUNT(*) FILTER (WHERE status IN %1$s)                                AS success_count,
                  COALESCE(SUM(total) FILTER (WHERE status IN %1$s), 0)                 AS success_revenue,
                  COUNT(*) FILTER (WHERE status = 'ABANDONED')                          AS abandoned_count,
                  COALESCE(SUM(total) FILTER (WHERE status = 'ABANDONED'), 0)           AS abandoned_value,
                  COUNT(*) FILTER (WHERE status = 'PAYMENT_SUBMITTED')                  AS awaiting_count,
                  COALESCE(SUM(total) FILTER (WHERE status = 'PAYMENT_SUBMITTED'), 0)   AS awaiting_value,
                  COUNT(*) FILTER (WHERE status = 'PENDING')                            AS pending_count,
                  COALESCE(SUM(total) FILTER (WHERE status = 'PENDING'), 0)             AS pending_value,
                  COUNT(*) FILTER (WHERE status = 'CANCELLED')                          AS cancelled_count,
                  COALESCE(SUM(total) FILTER (WHERE status IN %1$s AND mode = 'RETAIL'), 0)    AS retail_revenue,
                  COALESCE(SUM(total) FILTER (WHERE status IN %1$s AND mode = 'WHOLESALE'), 0) AS wholesale_revenue,
                  COUNT(*) FILTER (WHERE status IN %1$s AND mode = 'RETAIL')            AS retail_count,
                  COUNT(*) FILTER (WHERE status IN %1$s AND mode = 'WHOLESALE')         AS wholesale_count
                FROM orders
                WHERE created_at >= :fromTs AND created_at < :toTs
                """.formatted(PAID);
        return jdbc.queryForObject(sql, range(from, to), (rs, i) -> {
            long total = rs.getLong("total_orders");
            long success = rs.getLong("success_count");
            BigDecimal revenue = rs.getBigDecimal("success_revenue");
            BigDecimal conversion = total == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(success * 100.0 / total).setScale(2, RoundingMode.HALF_UP);
            BigDecimal aov = success == 0 ? BigDecimal.ZERO
                    : revenue.divide(BigDecimal.valueOf(success), 2, RoundingMode.HALF_UP);
            return new Summary(total, success, revenue,
                    rs.getLong("abandoned_count"), rs.getBigDecimal("abandoned_value"),
                    rs.getLong("awaiting_count"), rs.getBigDecimal("awaiting_value"),
                    rs.getLong("pending_count"), rs.getBigDecimal("pending_value"),
                    rs.getLong("cancelled_count"), conversion, aov,
                    rs.getBigDecimal("retail_revenue"), rs.getBigDecimal("wholesale_revenue"),
                    rs.getLong("retail_count"), rs.getLong("wholesale_count"));
        });
    }

    @Transactional(readOnly = true)
    public List<DailyPoint> daily(LocalDate from, LocalDate to) {
        String sql = """
                SELECT d.day,
                  COUNT(o.id) FILTER (WHERE o.status IN %1$s)                       AS success_count,
                  COALESCE(SUM(o.total) FILTER (WHERE o.status IN %1$s), 0)         AS revenue,
                  COUNT(o.id) FILTER (WHERE o.status = 'ABANDONED')                 AS abandoned_count,
                  COALESCE(SUM(o.total) FILTER (WHERE o.status = 'ABANDONED'), 0)   AS abandoned_value,
                  COUNT(o.id) FILTER (WHERE o.status = 'PAYMENT_SUBMITTED')         AS awaiting_count,
                  COUNT(o.id) FILTER (WHERE o.status = 'PENDING')                   AS pending_count,
                  COUNT(o.id) FILTER (WHERE o.status = 'CANCELLED')                 AS cancelled_count
                FROM (
                  SELECT CAST(g AS date) AS day
                  FROM generate_series(CAST(:fromDate AS date), CAST(:toDate AS date), interval '1 day') AS g
                ) d
                LEFT JOIN orders o
                  ON o.created_at >= :fromTs AND o.created_at < :toTs
                 AND CAST(o.created_at AT TIME ZONE :tz AS date) = d.day
                GROUP BY d.day
                ORDER BY d.day
                """.formatted(PAID);
        return jdbc.query(sql, range(from, to), (rs, i) -> new DailyPoint(
                rs.getDate("day").toLocalDate(),
                rs.getLong("success_count"), rs.getBigDecimal("revenue"),
                rs.getLong("abandoned_count"), rs.getBigDecimal("abandoned_value"),
                rs.getLong("awaiting_count"), rs.getLong("pending_count"), rs.getLong("cancelled_count")));
    }

    @Transactional(readOnly = true)
    public List<TopProduct> topProducts(LocalDate from, LocalDate to) {
        String sql = """
                SELECT oi.product_id, oi.product_name,
                       p.images ->> 0      AS image_url,
                       SUM(oi.qty)         AS qty,
                       SUM(oi.stock_units) AS units,
                       SUM(oi.subtotal)    AS revenue
                FROM order_items oi
                JOIN orders o ON o.id = oi.order_id
                LEFT JOIN products p ON p.id = oi.product_id
                WHERE o.status IN %s
                  AND o.created_at >= :fromTs AND o.created_at < :toTs
                GROUP BY oi.product_id, oi.product_name, p.images ->> 0
                ORDER BY revenue DESC, units DESC
                LIMIT 10
                """.formatted(PAID);
        return jdbc.query(sql, range(from, to), (rs, i) -> new TopProduct(
                (Long) rs.getObject("product_id", Long.class), rs.getString("product_name"),
                rs.getString("image_url"), rs.getLong("qty"), rs.getLong("units"),
                rs.getBigDecimal("revenue")));
    }

    private MapSqlParameterSource range(LocalDate from, LocalDate to) {
        if (from == null || to == null) throw ApiException.badRequest("INVALID_RANGE", "from and to are required");
        if (to.isBefore(from)) throw ApiException.badRequest("INVALID_RANGE", "'to' must not be before 'from'");
        if (ChronoUnit.DAYS.between(from, to) > 366) {
            throw ApiException.badRequest("INVALID_RANGE", "Range is limited to one year");
        }
        var zone = props.zone();
        return new MapSqlParameterSource()
                .addValue("fromTs", Timestamp.from(from.atStartOfDay(zone).toInstant()))
                .addValue("toTs", Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()))
                .addValue("fromDate", java.sql.Date.valueOf(from))
                .addValue("toDate", java.sql.Date.valueOf(to))
                .addValue("tz", zone.getId());
    }
}
