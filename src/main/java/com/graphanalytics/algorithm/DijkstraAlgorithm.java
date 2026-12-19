package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.Arrays;

/** Dijkstra's shortest path with a binary heap; stops as soon as the target is settled. */
public class DijkstraAlgorithm implements GraphAlgorithm<PathResult> {

    private final String sourceId;
    private final String targetId;

    public DijkstraAlgorithm(String sourceId, String targetId) {
        this.sourceId = sourceId;
        this.targetId = targetId;
    }

    @Override
    public PathResult execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int source = g.indexOf(sourceId);
        int target = g.indexOf(targetId);
        if (source < 0 || target < 0) {
            return PathSupport.unreachable();
        }

        double[] dist = new double[g.n];
        Arrays.fill(dist, Double.POSITIVE_INFINITY);
        int[] previous = new int[g.n];
        Arrays.fill(previous, -1);
        boolean[] settled = new boolean[g.n];

        MinHeap heap = new MinHeap(g.n);
        dist[source] = 0.0;
        heap.push(0.0, source);

        while (!heap.isEmpty()) {
            int v = heap.pop();
            if (settled[v]) continue;
            if (v == target) break;
            settled[v] = true;

            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                if (settled[w]) continue;
                double candidate = dist[v] + g.outWeight[e];
                if (candidate < dist[w]) {
                    dist[w] = candidate;
                    previous[w] = v;
                    heap.push(candidate, w);
                }
            }
        }

        if (dist[target] == Double.POSITIVE_INFINITY) {
            return PathSupport.unreachable();
        }
        return PathSupport.path(g, previous, target, dist[target]);
    }
}
