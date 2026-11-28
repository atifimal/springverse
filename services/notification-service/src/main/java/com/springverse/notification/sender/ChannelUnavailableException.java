package com.springverse.notification.sender;

/** A temporary failure: trying again later may work, so the record goes to a retry topic. */
public class ChannelUnavailableException extends RuntimeException {

    public ChannelUnavailableException(String message) {
        super(message);
    }
}
