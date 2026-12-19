package com.graphanalytics.service;

import com.graphanalytics.domain.AdjacencyListGraph;

public class GraphValidator {

    public static void validateNoNegativeWeights(AdjacencyListGraph graph) {
        // Walks the edges in place: a snapshot here would copy the whole graph just to read weights.
        boolean[] negative = {false};
        graph.forEachEdge((source, target, weight) -> {
            negative[0] = weight < 0;
            return !negative[0];
        });
        if (negative[0]) {
            throw new IllegalArgumentException(
                    "Graph contains negative edge weights, which is not supported by this algorithm.");
        }
    }

    public static void validateNotEmpty(AdjacencyListGraph graph) {
        if (graph.getNodeCount() == 0) {
            throw new IllegalArgumentException("Graph is empty.");
        }
    }
}
