package com.springverse.order.order;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Bound to the <i>orders</i> datasource because it sits in the package that
 * {@code OrdersDataSourceConfig}'s {@code @EnableJpaRepositories} scans.
 */
public interface OrderRepository extends JpaRepository<Order, UUID> {

    /** Loads the items in the same query, avoiding the N+1 problem when mapping to a response. */
    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsById(UUID id);

    @EntityGraph(attributePaths = "items")
    List<Order> findByCustomerIdOrderByCreatedAtDesc(String customerId);
}
