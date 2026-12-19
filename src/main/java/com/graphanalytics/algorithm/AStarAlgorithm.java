package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.Arrays;

/** A* search: Dijkstra ordered by cost so far plus the heuristic's estimate of the rest. */
public class AStarAlgorithm implements GraphAlgorithm<PathResult> {

    private final String sourceId;
    private final String targetId;
    private final AStarHeuristic heuristic;

    public AStarAlgorithm(String sourceId, String targetId, AStarHeuristic heuristic) {
        this.sourceId = sourceId;
        this.targetId = targetId;
        this.heuristic = heuristic != null ? heuristic : new EuclideanHeuristic();
    }

    @Override
    public PathResult execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int source = g.indexOf(sourceId);
        int target = g.indexOf(targetId);
        if (source < 0 || target < 0) {
            return PathSupport.unreachable();
        }

        double[] gScore = new double[g.n];
        Arrays.fill(gScore, Double.POSITIVE_INFINITY);
        double[] estimate = new double[g.n]; // heuristic, computed once per node
        Arrays.fill(estimate, Double.NaN);
        int[] previous = new int[g.n];
        Arrays.fill(previous, -1);
        boolean[] closed = new boolean[g.n];

        MinHeap open = new MinHeap(g.n);
        gScore[source] = 0.0;
        open.push(estimate(graph, g, estimate, source), source);

        while (!open.isEmpty()) {
            int v = open.pop();
            if (v == target) {
                return PathSupport.path(g, previous, target, gScore[target]);
            }
            if (closed[v]) continue;
            closed[v] = true;

            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                if (closed[w]) continue;
                double tentative = gScore[v] + g.outWeight[e];
                if (tentative < gScore[w]) {
                    previous[w] = v;
                    gScore[w] = tentative;
                    open.push(tentative + estimate(graph, g, estimate, w), w);
                }
            }
        }
        return PathSupport.unreachable();
    }

    private double estimate(AdjacencyListGraph graph, GraphSnapshot g, double[] cache, int node) {
        if (Double.isNaN(cache[node])) {
            cache[node] = heuristic.calculate(graph, g.ids[node], targetId);
        }
        return cache[node];
    }
}
