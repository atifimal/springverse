package com.springverse.product.product;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public final class ProductDtos {

    private ProductDtos() {
    }

    public record CreateProductRequest(
            @NotBlank String sku,
            @NotBlank String name,
            String description,
            @NotBlank String category,
            @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal price,
            @Min(0) int stock) {
    }

    public record UpdateProductRequest(
            @NotBlank String name,
            String description,
            @NotBlank String category,
            @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal price) {
    }

    public record ReserveRequest(@Min(1) int quantity) {
    }

    /**
     * What gets cached, in Caffeine as an object and in Redis as JSON. Caching this DTO rather than the
     * entity keeps the cache format independent of the persistence model.
     */
    public record ProductResponse(
            Long id,
            String sku,
            String name,
            String description,
            String category,
            BigDecimal price,
            int stock,
            Instant updatedAt) {

        static ProductResponse from(Product product) {
            return new ProductResponse(product.id(), product.sku(), product.name(), product.description(),
                    product.category(), product.price(), product.stock(), product.updatedAt());
        }
    }
}
