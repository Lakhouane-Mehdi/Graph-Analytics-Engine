package com.graphanalytics.benchmark;

import com.graphanalytics.domain.AdjacencyListGraph;

import java.io.IOException;

/**
 * Prints how much heap a graph keeps alive: the total of a live-object class histogram
 * (jcmd GC.class_histogram, which runs a full GC first) with and without a graph in memory.
 * By default the graph has 100,000 nodes with x/y coordinates and about 500,000 undirected edges.
 *
 * <p>Run after ./mvnw -P bench test-compile:
 * <pre>java -cp target/classes:target/test-classes com.graphanalytics.benchmark.GraphFootprint [nodes]</pre>
 * (use ; instead of : between the two paths on Windows).
 */
public final class GraphFootprint {

    public static void main(String[] args) throws IOException, InterruptedException {
        int nodes = args.length > 0 ? Integer.parseInt(args[0]) : 100_000;

        long before = liveBytes();
        AdjacencyListGraph graph = BenchGraphs.random(nodes, 42);
        long after = liveBytes();

        long bytes = after - before;
        long entries = graph.getEdgeCount();
        System.out.printf("nodes=%d storedEdges=%d retained=%.1f MB  (%.0f bytes per node incl. its edges)%n",
                nodes, entries, bytes / 1e6, (double) bytes / nodes);
    }

    /** Total bytes of live objects, from the JVM's own class histogram. */
    private static long liveBytes() throws IOException, InterruptedException {
        String jcmd = System.getProperty("java.home") + "/bin/jcmd";
        Process p = new ProcessBuilder(jcmd, String.valueOf(ProcessHandle.current().pid()), "GC.class_histogram")
                .redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes());
        p.waitFor();
        for (String line : output.split("\\R")) {
            if (line.startsWith("Total")) {
                String[] parts = line.trim().split("\\s+");
                return Long.parseLong(parts[2]);
            }
        }
        throw new IllegalStateException("No class histogram from jcmd:\n" + output);
    }
}
