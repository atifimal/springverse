package com.springverse.product.product;

import org.springframework.data.repository.ListCrudRepository;

import java.util.List;

/** Spring Data JDBC derives the SQL from the method names, as Spring Data JPA does. */
public interface ProductRepository extends ListCrudRepository<Product, Long> {

    List<Product> findByCategoryOrderByName(String category);

    boolean existsBySku(String sku);
}
