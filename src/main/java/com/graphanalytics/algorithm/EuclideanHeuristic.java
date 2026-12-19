package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;
import com.graphanalytics.domain.Node;

/**
 * Straight-line distance between the nodes' "x"/"y" properties, multiplied by a scale.
 * <p>
 * Coordinates are layout positions, not costs, so the raw distance can be larger than the
 * real remaining cost, which would make A* return non-optimal paths. Use
 * {@link #admissibleFor(AdjacencyListGraph)} to get a scale that keeps the estimate a lower bound.
 */
public class EuclideanHeuristic implements AStarHeuristic {

    private final double scale;

    public EuclideanHeuristic() {
        this(1.0);
    }

    public EuclideanHeuristic(double scale) {
        this.scale = scale;
    }

    /**
     * Builds a heuristic that never overestimates on this graph.
     * <p>
     * The scale is the smallest weight-to-length ratio over all edges. Every edge then costs at
     * least {@code scale * its length}, and by the triangle inequality any path to the target costs
     * at least {@code scale * the straight-line distance}, so the estimate is admissible and
     * consistent. If any node lacks coordinates the scale is 0 and A* behaves like Dijkstra.
     */
    public static EuclideanHeuristic admissibleFor(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        double[] x = new double[g.n];
        double[] y = new double[g.n];
        for (int v = 0; v < g.n; v++) {
            double[] c = coordinates(g.nodes[v]);
            if (c == null) {
                return new EuclideanHeuristic(0.0);
            }
            x[v] = c[0];
            y[v] = c[1];
        }
        double scale = Double.POSITIVE_INFINITY;
        for (int v = 0; v < g.n; v++) {
            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                double length = Math.hypot(x[v] - x[w], y[v] - y[w]);
                if (length > 0) {
                    scale = Math.min(scale, g.outWeight[e] / length);
                }
            }
        }
        if (!Double.isFinite(scale) || scale < 0) {
            scale = 0.0;
        }
        return new EuclideanHeuristic(scale);
    }

    public double getScale() {
        return scale;
    }

    @Override
    public double calculate(AdjacencyListGraph graph, String nodeId, String targetId) {
        if (scale == 0.0) {
            return 0.0;
        }
        var nodeOpt = graph.getNode(nodeId);
        var targetOpt = graph.getNode(targetId);
        if (nodeOpt.isEmpty() || targetOpt.isEmpty()) {
            return 0.0;
        }

        double[] a = coordinates(nodeOpt.get());
        double[] b = coordinates(targetOpt.get());
        if (a == null || b == null) {
            return 0.0;
        }
        return scale * Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    private static double[] coordinates(Node node) {
        Object x = node.getProperty("x");
        Object y = node.getProperty("y");
        if (x instanceof Number nx && y instanceof Number ny) {
            return new double[] { nx.doubleValue(), ny.doubleValue() };
        }
        return null;
    }
}
