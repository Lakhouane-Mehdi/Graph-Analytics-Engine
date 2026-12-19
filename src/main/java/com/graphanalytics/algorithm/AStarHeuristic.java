package com.graphanalytics.algorithm;

import com.graphanalytics.domain.GraphSnapshot;

/** Estimate of the remaining cost from {@code node} to {@code target}, both snapshot indexes. */
public interface AStarHeuristic {
    double calculate(GraphSnapshot graph, int node, int target);
}
