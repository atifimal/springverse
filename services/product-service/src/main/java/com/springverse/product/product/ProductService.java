package com.springverse.product.product;

import com.springverse.common.error.NotFoundException;
import com.springverse.product.cache.CacheNames;
import com.springverse.product.product.ProductDtos.CreateProductRequest;
import com.springverse.product.product.ProductDtos.ProductResponse;
import com.springverse.product.product.ProductDtos.UpdateProductRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The cache annotations in one place:
 * <ul>
 *   <li>{@link Cacheable}: return the cached value if there is one, otherwise run the method and cache the
 *       result. {@code sync = true} lets only one thread per key run the method on a miss (no stampede).</li>
 *   <li>{@link CachePut}: always run the method and overwrite the cached value with the result.</li>
 *   <li>{@link CacheEvict}: remove an entry, or with {@code allEntries} the whole cache.</li>
 * </ul>
 * The cache manager behind them is the two-level one from {@code com.springverse.product.cache}. This class
 * does not know about Caffeine or Redis.
 *
 * <p>Cache updates happen <i>after</i> the transaction commits, because the caching advice is ordered outside
 * the transaction advice (see {@code CacheConfig}). Otherwise a rolled-back change could end up in the cache.
 */
@Service
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);

    private final ProductRepository repository;

    public ProductService(ProductRepository repository) {
        this.repository = repository;
    }

    @Cacheable(cacheNames = CacheNames.PRODUCTS, key = "#id", sync = true)
    @Transactional(readOnly = true)
    public ProductResponse get(long id) {
        log.info("Cache miss: loading product {} from the database", id);
        return ProductResponse.from(find(id));
    }

    @Cacheable(cacheNames = CacheNames.PRODUCTS_BY_CATEGORY, key = "#category", sync = true)
    @Transactional(readOnly = true)
    public List<ProductResponse> findByCategory(String category) {
        log.info("Cache miss: loading category '{}' from the database", category);
        return repository.findByCategoryOrderByName(category).stream().map(ProductResponse::from).toList();
    }

    @CacheEvict(cacheNames = CacheNames.PRODUCTS_BY_CATEGORY, key = "#request.category()")
    @Transactional
    public ProductResponse create(CreateProductRequest request) {
        if (repository.existsBySku(request.sku())) {
            throw new IllegalStateException("A product with SKU '%s' already exists".formatted(request.sku()));
        }
        Product saved = repository.save(Product.create(request.sku(), request.name(), request.description(),
                request.category(), request.price(), request.stock()));
        return ProductResponse.from(saved);
    }

    /** The product may move to another category, so every category list is dropped. */
    @Caching(
            put = @CachePut(cacheNames = CacheNames.PRODUCTS, key = "#id"),
            evict = @CacheEvict(cacheNames = CacheNames.PRODUCTS_BY_CATEGORY, allEntries = true))
    @Transactional
    public ProductResponse update(long id, UpdateProductRequest request) {
        Product updated = find(id).withDetails(request.name(), request.description(), request.category(), request.price());
        return ProductResponse.from(repository.save(updated));
    }

    /** Called by {@code StockService} while it holds the distributed lock for this product. */
    @Caching(
            put = @CachePut(cacheNames = CacheNames.PRODUCTS, key = "#id"),
            evict = @CacheEvict(cacheNames = CacheNames.PRODUCTS_BY_CATEGORY, allEntries = true))
    @Transactional
    public ProductResponse decreaseStock(long id, int quantity) {
        return ProductResponse.from(repository.save(find(id).withStockDecreasedBy(quantity)));
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = CacheNames.PRODUCTS, key = "#id"),
            @CacheEvict(cacheNames = CacheNames.PRODUCTS_BY_CATEGORY, allEntries = true)})
    @Transactional
    public void delete(long id) {
        repository.delete(find(id));
    }

    private Product find(long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Product", id));
    }
}
