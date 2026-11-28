package com.springverse.common.error;

/**
 * Thrown when a requested resource does not exist. Mapped to HTTP 404 by {@link GlobalExceptionHandler}.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String resource, Object id) {
        super("%s with id '%s' was not found".formatted(resource, id));
    }
}
