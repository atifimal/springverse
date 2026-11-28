package com.springverse.notification.sender;

/** A permanent failure: retrying cannot help, so the record goes straight to the dead letter topic. */
public class RecipientRejectedException extends RuntimeException {

    public RecipientRejectedException(String message) {
        super(message);
    }
}
