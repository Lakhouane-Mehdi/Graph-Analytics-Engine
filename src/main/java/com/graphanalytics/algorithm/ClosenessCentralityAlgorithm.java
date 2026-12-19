package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Closeness centrality with the Wasserman–Faust correction, so graphs that are
 * not fully connected still get meaningful scores:
 *
 * <pre>  C(u) = (r / (n - 1)) * (r / sum of distances to the r reachable nodes)</pre>
 *
 * For a connected graph r = n - 1 and this is the classic (n - 1) / sum.
 * A node that reaches nothing scores 0. Distances follow outgoing edges.
 *
 * <p>Weights must be non-negative (the service rejects others). If every reachable node is at
 * distance 0 (zero-weight edges only), true closeness would be infinite; the score is then just
 * r / (n - 1). That is lower than a tiny positive distance would give, so avoid zero weights
 * when closeness matters.
 *
 * <p>Runs one Dijkstra per node, O(n (n + m) log n) in total, spread over all cores.
 */
public class ClosenessCentralityAlgorithm implements GraphAlgorithm<Map<String, Double>> {

    private final Deadline deadline;

    public ClosenessCentralityAlgorithm() {
        this(Deadline.NONE);
    }

    /** Checks the deadline before each source node's search, in every parallel chunk. */
    public ClosenessCentralityAlgorithm(Deadline deadline) {
        this.deadline = deadline;
    }

    @Override
    public Map<String, Double> execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        Map<String, Double> centralityScores = new HashMap<>();
        int n = g.n;

        if (n <= 1) {
            for (String id : g.ids) {
                centralityScores.put(id, 0.0);
            }
            return centralityScores;
        }

        // Every source is independent: chunks of sources run in parallel, each with its own
        // scratch arrays, and every score depends only on its own source.
        double[] scores = new double[n];
        SourceChunks.map(n, chunk -> {
            double[] dist = new double[n];
            boolean[] settled = new boolean[n];
            MinHeap heap = new MinHeap(16);
            for (int source = SourceChunks.start(chunk, n); source < SourceChunks.end(chunk, n); source++) {
                deadline.check();
                scores[source] = score(shortestPathsFrom(g, source, dist, settled, heap), n);
            }
            return chunk;
        });
        for (int v = 0; v < n; v++) {
            centralityScores.put(g.ids[v], scores[v]);
        }
        return centralityScores;
    }

    private static double score(Reach reach, int n) {
        if (reach.count == 0) {
            return 0.0;
        }
        double share = reach.count / (double) (n - 1);
        if (reach.distanceSum == 0) {
            // Only zero-weight edges: every reachable node is "at distance 0".
            return share;
        }
        return share * (reach.count / reach.distanceSum);
    }

    /** Number of other nodes reachable from the source and the sum of their distances. */
    private record Reach(int count, double distanceSum) {
    }

    /** Dijkstra from source over outgoing edges; dist, settled and heap are scratch space. */
    private static Reach shortestPathsFrom(GraphSnapshot g, int source, double[] dist, boolean[] settled,
                                           MinHeap heap) {
        Arrays.fill(dist, Double.POSITIVE_INFINITY);
        Arrays.fill(settled, false);
        heap.clear();
        dist[source] = 0.0;
        heap.push(0.0, source);

        int count = 0;
        double sum = 0;
        while (!heap.isEmpty()) {
            int v = heap.pop();
            if (settled[v]) continue;
            settled[v] = true;
            if (v != source) {
                count++;
                sum += dist[v];
            }
            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                if (settled[w]) continue;
                double candidate = dist[v] + g.outWeight[e];
                if (candidate < dist[w]) {
                    dist[w] = candidate;
                    heap.push(candidate, w);
                }
            }
        }
        return new Reach(count, sum);
    }
}
