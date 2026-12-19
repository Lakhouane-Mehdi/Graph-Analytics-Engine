package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Node;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/** Closeness and betweenness run in parallel; results must not depend on the thread count. */
class ParallelCentralityTest {

    private static AdjacencyListGraph randomGraph(boolean directed, int n, long seed) {
        Random rand = new Random(seed);
        AdjacencyListGraph g = new AdjacencyListGraph(directed);
        for (int i = 0; i < n; i++) g.addNode(new Node("N" + i));
        for (int i = 0; i < n * 4; i++) {
            int a = rand.nextInt(n), b = rand.nextInt(n);
            if (a == b) continue;
            double w = 1 + rand.nextInt(9) + rand.nextDouble();
            if (directed) g.addEdge("N" + a, "N" + b, w);
            else g.addUndirectedEdge("N" + a, "N" + b, w);
        }
        return g;
    }

    /** Runs the task with every parallel stream inside it confined to one thread. */
    private static <T> T onOneThread(Supplier<T> task) throws Exception {
        ForkJoinPool pool = new ForkJoinPool(1);
        try {
            return pool.submit(task::get).get();
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void sameScoresOnOneThreadAndOnAllCores() throws Exception {
        for (boolean directed : new boolean[]{false, true}) {
            AdjacencyListGraph g = randomGraph(directed, 600, directed ? 2 : 1);

            Map<String, Double> closeness = new ClosenessCentralityAlgorithm().execute(g);
            assertEquals(onOneThread(() -> new ClosenessCentralityAlgorithm().execute(g)), closeness);

            for (boolean weighted : new boolean[]{false, true}) {
                Map<String, Double> betweenness = new BetweennessCentralityAlgorithm(weighted).execute(g);
                // Exact equality: chunk totals are summed in a fixed order.
                assertEquals(onOneThread(() -> new BetweennessCentralityAlgorithm(weighted).execute(g)), betweenness,
                        (directed ? "directed" : "undirected") + (weighted ? " weighted" : " unweighted"));
            }
        }
    }

    @Test
    void betweennessOfAStarMatchesTheFormula() {
        // Star with centre C and k leaves: every leaf-to-leaf path goes through C,
        // so C scores k(k-1)/2 and the leaves 0. 300 leaves spread over many chunks.
        int k = 300;
        AdjacencyListGraph g = new AdjacencyListGraph(false);
        g.addNode(new Node("C"));
        for (int i = 0; i < k; i++) {
            g.addNode(new Node("L" + i));
            g.addUndirectedEdge("C", "L" + i, 1.0);
        }

        Map<String, Double> result = new BetweennessCentralityAlgorithm(false).execute(g);

        assertEquals(k * (k - 1) / 2.0, result.get("C"), 1e-9);
        assertEquals(0.0, result.get("L0"), 0.0);
        assertEquals(0.0, result.get("L" + (k - 1)), 0.0);
    }

    @Test
    void closenessOfAStarMatchesTheFormula() {
        // Centre reaches k leaves at distance 1: (k/k) * (k/k) = 1.
        // A leaf reaches the centre at 1 and k-1 leaves at 2: k / (1 + 2(k-1)).
        int k = 300;
        AdjacencyListGraph g = new AdjacencyListGraph(false);
        g.addNode(new Node("C"));
        for (int i = 0; i < k; i++) {
            g.addNode(new Node("L" + i));
            g.addUndirectedEdge("C", "L" + i, 1.0);
        }

        Map<String, Double> result = new ClosenessCentralityAlgorithm().execute(g);

        assertEquals(1.0, result.get("C"), 1e-12);
        assertEquals(k / (1.0 + 2.0 * (k - 1)), result.get("L7"), 1e-12);
    }
}
