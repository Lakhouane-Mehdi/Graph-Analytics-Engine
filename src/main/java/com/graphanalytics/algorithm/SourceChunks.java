package com.graphanalytics.algorithm;

import java.util.List;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/**
 * Splits the nodes 0..n-1 into a fixed number of contiguous chunks and processes them in
 * parallel. The chunks depend only on n, never on the number of cores, and results come back
 * in chunk order, so anything combined from them is the same on every run and machine.
 */
final class SourceChunks {

    /** Enough chunks to keep all cores busy even when some sources take longer than others. */
    private static final int MAX_CHUNKS = 256;

    private SourceChunks() {
    }

    static int count(int n) {
        return Math.min(n, MAX_CHUNKS);
    }

    static int start(int chunk, int n) {
        return (int) ((long) chunk * n / count(n));
    }

    static int end(int chunk, int n) {
        return start(chunk + 1, n);
    }

    /** Runs work for every chunk in parallel and returns the results in chunk order. */
    static <T> List<T> map(int n, IntFunction<T> work) {
        return IntStream.range(0, count(n)).parallel().mapToObj(work).toList();
    }
}
