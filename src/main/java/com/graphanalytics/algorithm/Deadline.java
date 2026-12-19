package com.graphanalytics.algorithm;

import java.time.Duration;

/**
 * A point in time after which a long-running algorithm gives up.
 *
 * <p>The JVM can't safely kill a busy thread, so algorithms call {@link #check()} at regular
 * points in their main loops (per source node, per iteration). The check costs one clock read.
 * Safe to share between the threads of a parallel algorithm: once it has passed, every thread
 * stops at its next check.
 */
public final class Deadline {

    /** Never expires. */
    public static final Deadline NONE = new Deadline(null, 0L);

    private final Duration limit;
    private final long endNanos;

    private Deadline(Duration limit, long endNanos) {
        this.limit = limit;
        this.endNanos = endNanos;
    }

    /** Expires once the given time has passed from now. Zero or negative means no limit. */
    public static Deadline after(Duration limit) {
        if (limit == null || limit.isZero() || limit.isNegative()) {
            return NONE;
        }
        return new Deadline(limit, System.nanoTime() + limit.toNanos());
    }

    /** Expires immediately: for tests. */
    static Deadline expired() {
        return new Deadline(Duration.ZERO, System.nanoTime());
    }

    /** Throws {@link AlgorithmTimeoutException} if the deadline has passed. */
    public void check() {
        if (limit != null && System.nanoTime() - endNanos >= 0) {
            throw new AlgorithmTimeoutException(limit);
        }
    }
}
