package com.springverse.product.lock;

/** The lock is busy for longer than the caller was willing to wait. Mapped to 409 by common-lib. */
public class LockUnavailableException extends IllegalStateException {

    public LockUnavailableException(String lockName) {
        super("Resource '%s' is busy, try again".formatted(lockName));
    }
}
