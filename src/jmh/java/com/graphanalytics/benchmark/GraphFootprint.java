package com.graphanalytics.benchmark;

import com.graphanalytics.domain.AdjacencyListGraph;

/**
 * Prints roughly how much heap a graph keeps alive: used heap after a full GC, with and
 * without a 100,000-node graph (about 500,000 undirected edges) in memory.
 * Run after ./mvnw -P bench test-compile:
 *   java -cp target/classes:target/test-classes com.graphanalytics.benchmark.GraphFootprint [nodes]
 * (use ; instead of : between the two paths on Windows).
 */
public final class GraphFootprint {

    public static void main(String[] args) throws InterruptedException {
        int nodes = args.length > 0 ? Integer.parseInt(args[0]) : 100_000;

        long before = usedAfterGc();
        AdjacencyListGraph graph = BenchGraphs.random(nodes, 42);
        long after = usedAfterGc();

        long bytes = after - before;
        long edges = graph.getEdgeCount();
        System.out.printf("nodes=%d storedEdges=%d retained=%.1f MB  %.0f bytes/node  %.0f bytes/stored edge%n",
                nodes, edges, bytes / 1e6, (double) bytes / nodes, (double) bytes / edges);
        if (graph.getNodeCount() < 0) {
            System.out.println(); // keep graph reachable until after the measurement
        }
    }

    private static long usedAfterGc() throws InterruptedException {
        Runtime rt = Runtime.getRuntime();
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(100);
        }
        return rt.totalMemory() - rt.freeMemory();
    }
}
