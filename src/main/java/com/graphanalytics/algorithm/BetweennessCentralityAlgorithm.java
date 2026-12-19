package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementation of Brandes' algorithm for calculating Betweenness Centrality.
 * It handles both unweighted (using BFS) and weighted (using Dijkstra) graphs.
 * Time complexity: O(VE) for unweighted, O(VE + V^2 log V) for weighted.
 *
 * <p>The searches from each source are independent, so chunks of sources run in parallel. Each
 * chunk adds into its own totals, which are then summed in chunk order: the floating-point result
 * is the same on every run, whatever the number of cores.
 */
public class BetweennessCentralityAlgorithm implements GraphAlgorithm<Map<String, Double>> {

    private static final double EPSILON = 1e-10;
    private final boolean isWeighted;
    private final Deadline deadline;

    public BetweennessCentralityAlgorithm(boolean isWeighted) {
        this(isWeighted, Deadline.NONE);
    }

    /** Checks the deadline before each source node's search, in every parallel chunk. */
    public BetweennessCentralityAlgorithm(boolean isWeighted, Deadline deadline) {
        this.isWeighted = isWeighted;
        this.deadline = deadline;
    }

    @Override
    public Map<String, Double> execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int n = g.n;
        double[] centrality = new double[n];

        List<double[]> partials = SourceChunks.map(n, chunk -> {
            Scratch s = new Scratch(g);
            for (int source = SourceChunks.start(chunk, n); source < SourceChunks.end(chunk, n); source++) {
                deadline.check();
                accumulate(g, source, s);
            }
            return s.centrality;
        });
        for (double[] partial : partials) {
            for (int v = 0; v < n; v++) {
                centrality[v] += partial[v];
            }
        }

        Map<String, Double> result = new HashMap<>();
        for (int v = 0; v < n; v++) {
            // For undirected graphs every path is counted from both ends, so halve.
            result.put(g.ids[v], g.directed ? centrality[v] : centrality[v] / 2.0);
        }
        return result;
    }

    /** Working arrays for one thread, reused for every source in its chunk. */
    private static final class Scratch {
        final double[] centrality;   // this chunk's share of the totals
        final int[] order;           // nodes in the order they were settled (Brandes' stack S)
        final double[] sigma;        // number of shortest paths
        final double[] dist;
        final double[] delta;
        // Predecessors of w sit in pred[g.inStart[w] .. + predCount[w]]: each one arrives over an
        // incoming edge of w, so in-degree slots are always enough.
        final int[] pred;
        final int[] predCount;
        final boolean[] expanded;
        final MinHeap heap = new MinHeap(16);

        Scratch(GraphSnapshot g) {
            centrality = new double[g.n];
            order = new int[g.n];
            sigma = new double[g.n];
            dist = new double[g.n];
            delta = new double[g.n];
            pred = new int[g.inSource.length];
            predCount = new int[g.n];
            expanded = new boolean[g.n];
        }
    }

    /** Brandes' dependency accumulation for one source, added into s.centrality. */
    private void accumulate(GraphSnapshot g, int source, Scratch s) {
        Arrays.fill(s.sigma, 0.0);
        Arrays.fill(s.dist, Double.POSITIVE_INFINITY);
        Arrays.fill(s.predCount, 0);
        s.sigma[source] = 1.0;
        s.dist[source] = 0.0;

        int settled = isWeighted ? dijkstra(g, source, s) : bfs(g, source, s);

        for (int i = 0; i < settled; i++) {
            s.delta[s.order[i]] = 0.0;
        }
        for (int i = settled - 1; i >= 0; i--) {
            int w = s.order[i];
            int base = g.inStart[w];
            for (int k = 0; k < s.predCount[w]; k++) {
                int v = s.pred[base + k];
                s.delta[v] += (s.sigma[v] / s.sigma[w]) * (1.0 + s.delta[w]);
            }
            if (w != source) {
                s.centrality[w] += s.delta[w];
            }
        }
    }

    private static int bfs(GraphSnapshot g, int source, Scratch s) {
        int[] queue = s.order; // BFS settles nodes in queue order, so the queue is the stack
        int head = 0, tail = 0;
        queue[tail++] = source;
        while (head < tail) {
            int v = queue[head++];
            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                if (s.dist[w] == Double.POSITIVE_INFINITY) {
                    queue[tail++] = w;
                    s.dist[w] = s.dist[v] + 1.0;
                }
                if (s.dist[w] == s.dist[v] + 1.0) {
                    s.sigma[w] += s.sigma[v];
                    s.pred[g.inStart[w] + s.predCount[w]++] = v;
                }
            }
        }
        return tail;
    }

    private static int dijkstra(GraphSnapshot g, int source, Scratch s) {
        Arrays.fill(s.expanded, false);
        s.heap.clear();
        s.heap.push(0.0, source);
        int settled = 0;

        while (!s.heap.isEmpty()) {
            int v = s.heap.pop();
            if (s.expanded[v]) continue;
            s.expanded[v] = true;
            s.order[settled++] = v;

            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                // An expanded node's path count is final and already passed on. A zero-weight edge
                // back to it (or a self-loop) ties its distance but must not add paths to it.
                if (s.expanded[w]) continue;
                double candidate = s.dist[v] + g.outWeight[e];
                if (candidate < s.dist[w] - EPSILON) {
                    s.dist[w] = candidate;
                    s.heap.push(candidate, w);
                    s.sigma[w] = s.sigma[v];
                    s.predCount[w] = 0;
                    s.pred[g.inStart[w] + s.predCount[w]++] = v;
                } else if (Math.abs(candidate - s.dist[w]) < EPSILON) {
                    s.sigma[w] += s.sigma[v];
                    s.pred[g.inStart[w] + s.predCount[w]++] = v;
                }
            }
        }
        return settled;
    }
}
