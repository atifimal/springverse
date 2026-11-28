package com.springverse.product.product;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A Spring Data JDBC aggregate. Unlike JPA there is no persistence context, no lazy loading and no dirty
 * checking: {@code save()} writes exactly what it is given, so an immutable record works well.
 * Column names are derived from component names ({@code updatedAt} → {@code updated_at}).
 *
 * <p>{@code id == null} means "new" and makes {@code save()} insert; Spring Data JDBC then returns a copy with
 * the generated id. {@link Version} adds optimistic locking: saving a stale copy fails.
 */
@Table("products")
public record Product(
        @Id Long id,
        String sku,
        String name,
        String description,
        String category,
        BigDecimal price,
        int stock,
        @Version Long version,
        Instant updatedAt) {

    public static Product create(String sku, String name, String description, String category, BigDecimal price, int stock) {
        return new Product(null, sku, name, description, category, price, stock, null, Instant.now());
    }

    public Product withDetails(String name, String description, String category, BigDecimal price) {
        return new Product(id, sku, name, description, category, price, stock, version, Instant.now());
    }

    public Product withStockDecreasedBy(int quantity) {
        if (quantity > stock) {
            throw new IllegalStateException("Only %d of product %d left, %d requested".formatted(stock, id, quantity));
        }
        return new Product(id, sku, name, description, category, price, stock - quantity, version, Instant.now());
    }
}
