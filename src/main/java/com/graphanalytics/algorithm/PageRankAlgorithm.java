package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.HashMap;
import java.util.Map;

/**
 * Iterative PageRank. Rank from nodes with no outgoing edges is spread evenly over all nodes.
 * Stops after maxIterations or once the total change in one iteration drops below tolerance.
 */
public class PageRankAlgorithm implements GraphAlgorithm<Map<String, Double>> {

    private final double dampingFactor;
    private final int maxIterations;
    private final double tolerance;
    private final Deadline deadline;

    public PageRankAlgorithm(double dampingFactor, int maxIterations, double tolerance) {
        this(dampingFactor, maxIterations, tolerance, Deadline.NONE);
    }

    /** Checks the deadline once per iteration. */
    public PageRankAlgorithm(double dampingFactor, int maxIterations, double tolerance, Deadline deadline) {
        this.dampingFactor = dampingFactor;
        this.maxIterations = maxIterations;
        this.tolerance = tolerance;
        this.deadline = deadline;
    }

    public PageRankAlgorithm() {
        this(0.85, 100, 1e-6);
    }

    @Override
    public Map<String, Double> execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int n = g.n;
        Map<String, Double> result = new HashMap<>();
        if (n == 0) {
            return result;
        }

        double[] rank = new double[n];
        double[] next = new double[n];
        java.util.Arrays.fill(rank, 1.0 / n);

        for (int iteration = 0; iteration < maxIterations; iteration++) {
            deadline.check();
            double danglingSum = 0.0;
            for (int v = 0; v < n; v++) {
                if (g.outDegree(v) == 0) {
                    danglingSum += rank[v];
                }
            }

            double diff = 0.0;
            for (int v = 0; v < n; v++) {
                double rankSum = 0.0;
                for (int e = g.inStart[v]; e < g.inStart[v + 1]; e++) {
                    int u = g.inSource[e];
                    rankSum += rank[u] / g.outDegree(u); // u has an edge, so its degree is > 0
                }
                next[v] = (1.0 - dampingFactor) / n + dampingFactor * (rankSum + danglingSum / n);
                diff += Math.abs(next[v] - rank[v]);
            }

            double[] swap = rank;
            rank = next;
            next = swap;

            if (diff < tolerance) {
                break;
            }
        }

        for (int v = 0; v < n; v++) {
            result.put(g.ids[v], rank[v]);
        }
        return result;
    }
}
