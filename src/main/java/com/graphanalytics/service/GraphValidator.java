package com.graphanalytics.service;

import com.graphanalytics.domain.GraphSnapshot;

/** Checks run on the same snapshot the algorithm then runs on, so no edit can slip in between. */
public final class GraphValidator {

    private GraphValidator() {
    }

    public static void validateNoNegativeWeights(GraphSnapshot graph) {
        for (double weight : graph.outWeight) {
            if (weight < 0) {
                throw new IllegalArgumentException(
                        "Graph contains negative edge weights, which is not supported by this algorithm.");
            }
        }
    }

    public static void validateNotEmpty(GraphSnapshot graph) {
        if (graph.n == 0) {
            throw new IllegalArgumentException("Graph is empty.");
        }
    }
}
