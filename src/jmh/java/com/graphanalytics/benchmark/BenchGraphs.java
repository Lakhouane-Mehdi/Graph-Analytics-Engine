package com.graphanalytics.benchmark;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Node;

import java.util.Random;

/** Seeded random graphs shared by the benchmarks, so every run measures the same input. */
final class BenchGraphs {

    static final int EDGES_PER_NODE = 5;

    private BenchGraphs() {
    }

    /** Undirected graph with n nodes on a 1000x1000 plane and about 5n edges, weights 1-10. */
    static AdjacencyListGraph random(int n, long seed) {
        Random rand = new Random(seed);
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        for (int i = 0; i < n; i++) {
            Node node = new Node("N" + i);
            node.getProperties().put("x", rand.nextDouble() * 1000);
            node.getProperties().put("y", rand.nextDouble() * 1000);
            graph.addNode(node);
        }
        for (long i = 0; i < (long) n * EDGES_PER_NODE; i++) {
            int a = rand.nextInt(n), b = rand.nextInt(n);
            if (a != b) {
                graph.addUndirectedEdge("N" + a, "N" + b, 1 + rand.nextInt(10));
            }
        }
        return graph;
    }
}
