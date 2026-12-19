package com.graphanalytics.algorithm;

import com.graphanalytics.domain.GraphSnapshot;

/** Always 0, which makes A* behave exactly like Dijkstra's algorithm. */
public class ZeroHeuristic implements AStarHeuristic {

    @Override
    public double calculate(GraphSnapshot graph, int node, int target) {
        return 0.0;
    }
}
