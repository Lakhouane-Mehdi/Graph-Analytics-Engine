package com.graphanalytics.service;

import com.graphanalytics.algorithm.Deadline;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Admission control for the expensive algorithms (PageRank, Louvain, closeness, betweenness).
 *
 * <p>Closeness and betweenness already use every core, so running many at once only makes each
 * slower and lets a few clients starve everyone else. At most {@code maxConcurrent} run together;
 * later callers wait in arrival order for up to {@code queueWait}, then get a
 * {@link ServerBusyException}. Each run gets its own {@link Deadline}, started once it has a slot,
 * so waiting doesn't eat into the time limit.
 */
final class AlgorithmGate {

    /** No cap and no time limit. */
    static final AlgorithmGate UNLIMITED = new AlgorithmGate(Duration.ZERO, 0, Duration.ZERO);

    private final Duration timeLimit;
    private final Semaphore slots;   // null: no cap
    private final Duration queueWait;

    /**
     * @param timeLimit     how long one run may take; zero or negative means no limit
     * @param maxConcurrent runs allowed at once; zero or negative means no cap
     * @param queueWait     how long a caller waits for a free slot before being turned away
     */
    AlgorithmGate(Duration timeLimit, int maxConcurrent, Duration queueWait) {
        this.timeLimit = timeLimit;
        this.slots = maxConcurrent > 0 ? new Semaphore(maxConcurrent, true) : null;
        this.queueWait = queueWait.isNegative() ? Duration.ZERO : queueWait;
    }

    /** Runs work in a slot with a fresh deadline, waiting for a slot if all are taken. */
    <T> T run(Function<Deadline, T> work) {
        if (slots == null) {
            return work.apply(Deadline.after(timeLimit));
        }
        boolean acquired;
        try {
            acquired = slots.tryAcquire(queueWait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        if (!acquired) {
            throw new ServerBusyException(retryAfter());
        }
        try {
            return work.apply(Deadline.after(timeLimit));
        } finally {
            slots.release();
        }
    }

    private Duration retryAfter() {
        return queueWait.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : queueWait;
    }
}
