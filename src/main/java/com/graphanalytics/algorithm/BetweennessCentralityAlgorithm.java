package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Implementation of Brandes' algorithm for calculating Betweenness Centrality.
 * It handles both unweighted (using BFS) and weighted (using Dijkstra) graphs.
 * Time complexity: O(VE) for unweighted, O(VE + V^2 log V) for weighted.
 */
public class BetweennessCentralityAlgorithm implements GraphAlgorithm<Map<String, Double>> {

    private static final double EPSILON = 1e-10;
    private final boolean isWeighted;

    public BetweennessCentralityAlgorithm(boolean isWeighted) {
        this.isWeighted = isWeighted;
    }

    @Override
    public Map<String, Double> execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int n = g.n;
        double[] centrality = new double[n];

        // Scratch arrays reused for every source.
        int[] order = new int[n];        // nodes in the order they were settled (Brandes' stack S)
        double[] sigma = new double[n];  // number of shortest paths
        double[] dist = new double[n];
        double[] delta = new double[n];
        // Predecessors of w sit in pred[g.inStart[w] .. + predCount[w]]: each one arrives over an
        // incoming edge of w, so in-degree slots are always enough.
        int[] pred = new int[g.inSource.length];
        int[] predCount = new int[n];

        for (int s = 0; s < n; s++) {
            Arrays.fill(sigma, 0.0);
            Arrays.fill(dist, Double.POSITIVE_INFINITY);
            Arrays.fill(predCount, 0);
            sigma[s] = 1.0;
            dist[s] = 0.0;

            int settled = isWeighted
                    ? dijkstra(g, s, order, pred, predCount, sigma, dist)
                    : bfs(g, s, order, pred, predCount, sigma, dist);

            for (int i = 0; i < settled; i++) {
                delta[order[i]] = 0.0;
            }
            for (int i = settled - 1; i >= 0; i--) {
                int w = order[i];
                int base = g.inStart[w];
                for (int k = 0; k < predCount[w]; k++) {
                    int v = pred[base + k];
                    delta[v] += (sigma[v] / sigma[w]) * (1.0 + delta[w]);
                }
                if (w != s) {
                    centrality[w] += delta[w];
                }
            }
        }

        Map<String, Double> result = new HashMap<>();
        for (int v = 0; v < n; v++) {
            // For undirected graphs every path is counted from both ends, so halve.
            result.put(g.ids[v], g.directed ? centrality[v] : centrality[v] / 2.0);
        }
        return result;
    }

    private static int bfs(GraphSnapshot g, int s, int[] order, int[] pred, int[] predCount,
                           double[] sigma, double[] dist) {
        int[] queue = order; // BFS settles nodes in queue order, so the queue is the stack
        int head = 0, tail = 0;
        queue[tail++] = s;
        while (head < tail) {
            int v = queue[head++];
            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                if (dist[w] == Double.POSITIVE_INFINITY) {
                    queue[tail++] = w;
                    dist[w] = dist[v] + 1.0;
                }
                if (dist[w] == dist[v] + 1.0) {
                    sigma[w] += sigma[v];
                    pred[g.inStart[w] + predCount[w]++] = v;
                }
            }
        }
        return tail;
    }

    private static int dijkstra(GraphSnapshot g, int s, int[] order, int[] pred, int[] predCount,
                                double[] sigma, double[] dist) {
        boolean[] expanded = new boolean[g.n];
        MinHeap heap = new MinHeap(16);
        heap.push(0.0, s);
        int settled = 0;

        while (!heap.isEmpty()) {
            int v = heap.pop();
            if (expanded[v]) continue;
            expanded[v] = true;
            order[settled++] = v;

            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                double candidate = dist[v] + g.outWeight[e];
                if (candidate < dist[w] - EPSILON) {
                    dist[w] = candidate;
                    heap.push(candidate, w);
                    sigma[w] = sigma[v];
                    predCount[w] = 0;
                    pred[g.inStart[w] + predCount[w]++] = v;
                } else if (Math.abs(candidate - dist[w]) < EPSILON) {
                    sigma[w] += sigma[v];
                    pred[g.inStart[w] + predCount[w]++] = v;
                }
            }
        }
        return settled;
    }
}
