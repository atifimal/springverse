package com.springverse.analytics.query;

import com.springverse.analytics.query.AnalyticsRepository.DailySales;
import com.springverse.analytics.query.AnalyticsRepository.ProductSales;
import com.springverse.analytics.query.AnalyticsRepository.Summary;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Parameter constraints ({@code @Min}, {@code @Max}) are checked by Spring MVC's built-in method validation;
 * a violation becomes a 400 response.
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsRepository repository;

    public AnalyticsController(AnalyticsRepository repository) {
        this.repository = repository;
    }

    /** Per-day totals from the materialized view. */
    @GetMapping("/daily-sales")
    public List<DailySales> dailySales(@RequestParam(defaultValue = "30") @Min(1) @Max(730) int days) {
        return repository.dailySales(days);
    }

    /** Best-selling products by revenue, cancelled orders excluded. */
    @GetMapping("/top-products")
    public List<ProductSales> topProducts(@RequestParam(defaultValue = "30") @Min(1) @Max(730) int days,
                                          @RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit) {
        return repository.topProducts(days, limit);
    }

    /** Exact totals for the period, computed from the raw events. */
    @GetMapping("/summary")
    public SummaryResponse summary(@RequestParam(defaultValue = "30") @Min(1) @Max(730) int days) {
        Summary summary = repository.summary(days);
        long kept = summary.orders() - summary.cancellations();
        BigDecimal average = kept > 0
                ? summary.netRevenue().divide(BigDecimal.valueOf(kept), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        return new SummaryResponse(summary.orders(), summary.cancellations(), summary.netRevenue(), average, summary.customers());
    }

    public record SummaryResponse(long orders, long cancellations, BigDecimal netRevenue,
                                  BigDecimal averageOrderValue, long customers) {
    }
}
