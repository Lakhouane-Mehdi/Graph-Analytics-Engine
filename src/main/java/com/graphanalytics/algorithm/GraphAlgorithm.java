package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

/**
 * A graph algorithm. It runs on a {@link GraphSnapshot}, a frozen copy, so the caller can take
 * one snapshot per request, check it, and run on exactly the graph it checked.
 *
 * @param <T> the result type
 */
public interface GraphAlgorithm<T> {

    T execute(GraphSnapshot graph);

    /** Convenience for tests and one-off callers: snapshots the graph and runs on that. */
    default T execute(AdjacencyListGraph graph) {
        return execute(graph.snapshot());
    }
}
