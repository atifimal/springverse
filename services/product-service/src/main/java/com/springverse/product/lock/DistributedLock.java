package com.springverse.product.lock;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Runs code while holding a lock that is shared by every instance of the service.
 *
 * <p>How Redisson's {@link RLock} behaves:
 * <ul>
 *   <li><b>Wait time:</b> how long to wait for the lock before giving up ({@link LockUnavailableException}).</li>
 *   <li><b>Lease with a watchdog:</b> no lease time is given, so Redisson holds the lock for 30 seconds and keeps
 *       extending it while this JVM is alive. If the instance crashes, the lock expires instead of staying
 *       locked forever. A fixed lease would be risky the other way: work that takes longer than the lease
 *       would continue without the lock.</li>
 *   <li><b>Reentrant and owner-bound:</b> only the thread that took the lock can release it.</li>
 * </ul>
 * Limits: a single Redis node is a single point of truth. If it fails over to a replica that had not yet
 * received the lock, two holders are possible. Where that matters, protect the data itself as well
 * (fencing tokens, optimistic locking).
 */
@Component
public class DistributedLock {

    private static final String PREFIX = "springverse:lock:";

    private final RedissonClient redisson;

    public DistributedLock(RedissonClient redisson) {
        this.redisson = redisson;
    }

    public <T> T callLocked(String name, Duration wait, Supplier<T> action) {
        RLock lock = redisson.getLock(PREFIX + name);
        boolean acquired;
        try {
            acquired = lock.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LockUnavailableException(name);
        }
        if (!acquired) {
            throw new LockUnavailableException(name);
        }
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }
}
