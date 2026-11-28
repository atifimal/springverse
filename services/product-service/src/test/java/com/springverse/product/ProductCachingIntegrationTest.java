package com.springverse.product;

import com.springverse.product.cache.CacheInvalidation;
import com.springverse.product.cache.CacheInvalidationPublisher;
import com.springverse.product.cache.CacheNames;
import com.springverse.product.cache.CacheStatistics;
import com.springverse.product.cache.TwoLevelCacheManager;
import com.springverse.product.product.ProductDtos.CreateProductRequest;
import com.springverse.product.product.ProductDtos.ProductResponse;
import com.springverse.product.product.ProductDtos.UpdateProductRequest;
import com.springverse.product.product.ProductService;
import com.springverse.product.product.StockService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = "app.rate-limit.enabled=false")
class ProductCachingIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    ProductService productService;

    @Autowired
    StockService stockService;

    @Autowired
    TwoLevelCacheManager cacheManager;

    @Autowired
    CacheStatistics statistics;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JsonMapper jsonMapper;

    @Test
    void theSecondReadIsServedFromL1AndTheValueIsInRedis() {
        long id = newProduct("peripherals", 10).id();
        double missesBefore = misses();
        double l1HitsBefore = statistics.count(CacheNames.PRODUCTS, "l1_hit");

        productService.get(id);
        productService.get(id);

        assertThat(misses() - missesBefore).isEqualTo(1);
        assertThat(statistics.count(CacheNames.PRODUCTS, "l1_hit") - l1HitsBefore).isEqualTo(1);
        assertThat(redis.opsForValue().get("springverse:products::" + id)).contains("\"id\":" + id);
    }

    @Test
    void anInvalidationFromAnotherInstanceDropsL1AndTheNextReadComesFromRedis() {
        long id = newProduct("peripherals", 10).id();
        productService.get(id);
        assertThat(cacheManager.getCache(CacheNames.PRODUCTS).isCachedLocally(id)).isTrue();

        // Pretend another instance changed the product.
        String message = jsonMapper.writeValueAsString(new CacheInvalidation("other-instance", CacheNames.PRODUCTS, String.valueOf(id)));
        redis.convertAndSend(CacheInvalidationPublisher.CHANNEL, message);

        await().atMost(Duration.ofSeconds(5)).until(() -> !cacheManager.getCache(CacheNames.PRODUCTS).isCachedLocally(id));

        double l2HitsBefore = statistics.count(CacheNames.PRODUCTS, "l2_hit");
        productService.get(id);
        assertThat(statistics.count(CacheNames.PRODUCTS, "l2_hit") - l2HitsBefore).isEqualTo(1);
    }

    @Test
    void anUpdateRefreshesTheCachedValueWithoutAnotherDatabaseRead() {
        long id = newProduct("peripherals", 10).id();
        productService.get(id);

        productService.update(id, new UpdateProductRequest("Renamed", "new description", "peripherals", new BigDecimal("12.00")));
        double missesBefore = misses();

        assertThat(productService.get(id).name()).isEqualTo("Renamed");
        assertThat(misses()).isEqualTo(missesBefore);
    }

    @Test
    void creatingAProductEvictsItsCategoryList() {
        String category = "category-" + UUID.randomUUID();
        newProduct(category, 1);
        assertThat(productService.findByCategory(category)).hasSize(1);

        newProduct(category, 1);

        assertThat(productService.findByCategory(category)).hasSize(2);
    }

    @Test
    void theDistributedLockPreventsOverselling() throws Exception {
        long id = newProduct("peripherals", 5).id();

        List<Callable<Boolean>> buyers = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            buyers.add(() -> {
                try {
                    stockService.reserve(id, 1);
                    return true;
                } catch (IllegalStateException soldOut) {
                    return false;
                }
            });
        }

        int succeeded = 0;
        try (var executor = Executors.newFixedThreadPool(10)) {
            for (Future<Boolean> result : executor.invokeAll(buyers)) {
                if (result.get()) {
                    succeeded++;
                }
            }
        }

        assertThat(succeeded).isEqualTo(5);
        assertThat(productService.get(id).stock()).isZero();
    }

    private double misses() {
        return statistics.count(CacheNames.PRODUCTS, "miss");
    }

    private ProductResponse newProduct(String category, int stock) {
        return productService.create(new CreateProductRequest("SKU-" + UUID.randomUUID(), "Test product", null,
                category, new BigDecimal("10.00"), stock));
    }
}
