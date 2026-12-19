package com.graphanalytics.service;

import java.time.Duration;

/** Thrown when every slot for expensive algorithms stayed taken for the whole queue wait. */
public class ServerBusyException extends RuntimeException {

    private final Duration retryAfter;

    public ServerBusyException(Duration retryAfter) {
        super("The server is busy running other algorithms. Try again in a few seconds.");
        this.retryAfter = retryAfter;
    }

    /** A sensible wait before retrying, for the Retry-After header. */
    public Duration getRetryAfter() {
        return retryAfter;
    }
}
