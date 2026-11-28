package com.springverse.analytics.query;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Read queries, each one showing a different ClickHouse technique. Dates are returned as text
 * ({@code toString(day)}) and parsed in Java, which keeps the mapping independent of driver type handling.
 */
@Repository
public class AnalyticsRepository {

    private final JdbcTemplate jdbc;

    public AnalyticsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * From the pre-aggregated {@code daily_sales} table: reads a handful of rows however many orders there are.
     * Still needs GROUP BY, because rows of the same day may not have been merged yet; {@code uniqMerge} turns
     * the stored partial states into a distinct count.
     */
    public List<DailySales> dailySales(int days) {
        return jdbc.query("""
                        SELECT toString(day)              AS day,
                               sum(orders)                AS orders,
                               sum(cancellations)         AS cancellations,
                               sum(gross_revenue)         AS gross_revenue,
                               uniqMerge(unique_customers) AS unique_customers
                        FROM daily_sales
                        WHERE day >= today() - ?
                        GROUP BY day
                        ORDER BY day""",
                (rs, i) -> new DailySales(
                        LocalDate.parse(rs.getString("day")),
                        rs.getLong("orders"),
                        rs.getLong("cancellations"),
                        rs.getBigDecimal("gross_revenue"),
                        rs.getLong("unique_customers")),
                days);
    }

    /**
     * From the raw order lines. {@code FINAL} merges duplicates at read time: exact, but more work than a plain
     * read. Cancelled orders are left out with a subquery; ClickHouse turns {@code NOT IN (subquery)} into a hash
     * set lookup.
     */
    public List<ProductSales> topProducts(int days, int limit) {
        return jdbc.query("""
                        SELECT product_id,
                               sum(quantity)       AS units,
                               sum(revenue)        AS revenue,
                               uniqExact(order_id) AS orders
                        FROM order_items FINAL
                        WHERE occurred_at >= now64(3) - INTERVAL ? DAY
                          AND order_id NOT IN (SELECT order_id FROM order_events WHERE event_type = 'OrderCancelled')
                        GROUP BY product_id
                        ORDER BY revenue DESC
                        LIMIT ?""",
                (rs, i) -> new ProductSales(
                        rs.getString("product_id"),
                        rs.getLong("units"),
                        rs.getBigDecimal("revenue"),
                        rs.getLong("orders")),
                days, limit);
    }

    /**
     * Exact totals straight from the raw events, in a single pass: the -If combinator ({@code countIf},
     * {@code sumIf}, {@code uniqExactIf}) computes several filtered aggregates at once instead of one query each.
     */
    public Summary summary(int days) {
        return jdbc.queryForObject("""
                        SELECT countIf(event_type = 'OrderCreated')                 AS orders,
                               countIf(event_type = 'OrderCancelled')               AS cancellations,
                               sumIf(total_amount, event_type = 'OrderCreated'
                                     AND order_id NOT IN (SELECT order_id FROM order_events WHERE event_type = 'OrderCancelled'))
                                                                                    AS net_revenue,
                               uniqExactIf(customer_id, event_type = 'OrderCreated') AS customers
                        FROM order_events FINAL
                        WHERE occurred_at >= now64(3) - INTERVAL ? DAY""",
                (rs, i) -> new Summary(
                        rs.getLong("orders"),
                        rs.getLong("cancellations"),
                        rs.getBigDecimal("net_revenue"),
                        rs.getLong("customers")),
                days);
    }

    public record DailySales(LocalDate day, long orders, long cancellations, BigDecimal grossRevenue, long uniqueCustomers) {
    }

    public record ProductSales(String productId, long units, BigDecimal revenue, long orders) {
    }

    public record Summary(long orders, long cancellations, BigDecimal netRevenue, long customers) {
    }
}
