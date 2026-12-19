package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Node;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.Duration;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The slow algorithms stop once their deadline passes. */
class DeadlineTest {

    private static AdjacencyListGraph randomGraph(int n, long seed) {
        Random rand = new Random(seed);
        AdjacencyListGraph g = new AdjacencyListGraph(false);
        for (int i = 0; i < n; i++) g.addNode(new Node("N" + i));
        for (int i = 0; i < n * 5; i++) {
            int a = rand.nextInt(n), b = rand.nextInt(n);
            if (a != b) g.addUndirectedEdge("N" + a, "N" + b, 1 + rand.nextDouble());
        }
        return g;
    }

    @Test
    void everySlowAlgorithmStopsOnAnExpiredDeadline() {
        AdjacencyListGraph g = randomGraph(2000, 1); // spans many parallel chunks
        List<Executable> runs = List.of(
                () -> new ClosenessCentralityAlgorithm(Deadline.expired()).execute(g),
                () -> new BetweennessCentralityAlgorithm(false, Deadline.expired()).execute(g),
                () -> new BetweennessCentralityAlgorithm(true, Deadline.expired()).execute(g),
                () -> new PageRankAlgorithm(0.85, 100, 1e-6, Deadline.expired()).execute(g),
                () -> new LouvainAlgorithm(1.0, 100, Deadline.expired()).execute(g));
        for (Executable run : runs) {
            AlgorithmTimeoutException e = assertThrows(AlgorithmTimeoutException.class, run);
            assertEquals("The algorithm was stopped after the 0 ms time limit. Try a smaller graph.",
                    e.getMessage()); // the parallel ones must not wrap or lose the message
        }
    }

    @Test
    void noLimitAndAGenerousLimitLetThemFinish() {
        AdjacencyListGraph g = randomGraph(200, 2);
        assertEquals(200, new ClosenessCentralityAlgorithm(Deadline.NONE).execute(g).size());
        Deadline minute = Deadline.after(Duration.ofMinutes(1));
        assertEquals(200, new BetweennessCentralityAlgorithm(true, minute).execute(g).size());
        assertEquals(200, new LouvainAlgorithm(1.0, 100, minute).execute(g).size());
        assertSame(Deadline.NONE, Deadline.after(Duration.ZERO));
    }

    @Test
    void aParallelRunStopsSoonAfterTheDeadline() {
        // Closeness on 10,000 nodes takes seconds; with a 50 ms limit every chunk must give up quickly.
        AdjacencyListGraph g = randomGraph(10_000, 3);
        long start = System.nanoTime();
        assertThrows(AlgorithmTimeoutException.class,
                () -> new ClosenessCentralityAlgorithm(Deadline.after(Duration.ofMillis(50))).execute(g));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(elapsedMs < 1000, "took " + elapsedMs + " ms");
    }
}
