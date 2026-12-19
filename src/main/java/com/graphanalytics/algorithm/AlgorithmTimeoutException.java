package com.graphanalytics.algorithm;

import java.time.Duration;

/** Thrown when an algorithm runs past its {@link Deadline}. */
public class AlgorithmTimeoutException extends RuntimeException {

    // Only this constructor on purpose: with no (Throwable) constructor, a parallel stream
    // rethrows this exact exception (and its message) instead of wrapping a copy.
    public AlgorithmTimeoutException(Duration limit) {
        super("The algorithm was stopped after the " + format(limit)
                + " time limit. Try a smaller graph.");
    }

    private static String format(Duration limit) {
        long millis = limit.toMillis();
        return millis >= 1000 && millis % 1000 == 0 ? (millis / 1000) + " s" : millis + " ms";
    }
}
