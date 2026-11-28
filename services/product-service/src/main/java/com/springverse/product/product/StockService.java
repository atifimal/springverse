package com.springverse.product.product;

import com.springverse.product.lock.DistributedLock;
import com.springverse.product.product.ProductDtos.ProductResponse;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Stock reservation under a <b>distributed lock</b>: read stock, check it, write it back. Without the lock,
 * two requests (on the same or different instances) can both read "5 left" and both succeed.
 *
 * <p>The lock is taken <i>outside</i> the transaction ({@link ProductService#decreaseStock} has its own), so
 * it is only released after the commit. Released before the commit, the next holder could still read the old
 * stock.
 *
 * <p>For a single-row update like this one, the database could do it alone ({@code UPDATE ... SET stock =
 * stock - ? WHERE stock >= ?}, or the {@code @Version} column). A distributed lock is the tool when the
 * critical section spans more than one database row or system, e.g. calling a payment provider.
 */
@Service
public class StockService {

    private static final Duration LOCK_WAIT = Duration.ofSeconds(3);

    private final DistributedLock lock;
    private final ProductService productService;

    public StockService(DistributedLock lock, ProductService productService) {
        this.lock = lock;
        this.productService = productService;
    }

    public ProductResponse reserve(long productId, int quantity) {
        return lock.callLocked("product-stock:" + productId, LOCK_WAIT,
                () -> productService.decreaseStock(productId, quantity));
    }
}
