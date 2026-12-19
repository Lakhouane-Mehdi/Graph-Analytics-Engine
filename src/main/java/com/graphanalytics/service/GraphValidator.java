package com.graphanalytics.service;

import com.graphanalytics.domain.AdjacencyListGraph;

public class GraphValidator {

    public static void validateNoNegativeWeights(AdjacencyListGraph graph) {
        for (double weight : graph.snapshot().outWeight) {
            if (weight < 0) {
                throw new IllegalArgumentException(
                        "Graph contains negative edge weights, which is not supported by this algorithm.");
            }
        }
    }

    public static void validateNotEmpty(AdjacencyListGraph graph) {
        if (graph.getNodeCount() == 0) {
            throw new IllegalArgumentException("Graph is empty.");
        }
    }
}
