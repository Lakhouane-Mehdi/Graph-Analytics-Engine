package com.graphanalytics.benchmark;

import com.graphanalytics.algorithm.*;
import com.graphanalytics.domain.AdjacencyListGraph;
import org.openjdk.jmh.annotations.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Average run time of each algorithm on seeded random graphs (about 5 edges per node).
 * Run: ./mvnw -P bench test-compile exec:exec
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgs = {"-Xms2g", "-Xmx2g"})
public class AlgorithmBenchmark {

    @State(Scope.Benchmark)
    public static class Graphs {
        @Param({"1000", "10000"})
        public int nodes;

        AdjacencyListGraph graph;
        String source;
        String target;
        AStarHeuristic heuristic;

        @Setup
        public void setUp() {
            graph = BenchGraphs.random(nodes, 42);
            source = "N0";
            target = "N" + (nodes - 1);
            heuristic = EuclideanHeuristic.admissibleFor(graph);
        }
    }

    /** Centrality runs a shortest-path search from every node, so it gets the small graph only. */
    @State(Scope.Benchmark)
    public static class SmallGraph {
        AdjacencyListGraph graph;

        @Setup
        public void setUp() {
            graph = BenchGraphs.random(1000, 42);
        }
    }

    @Benchmark
    public AdjacencyListGraph buildGraph(Graphs g) {
        return BenchGraphs.random(g.nodes, 7);
    }

    @Benchmark
    public PathResult dijkstra(Graphs g) {
        return new DijkstraAlgorithm(g.source, g.target).execute(g.graph);
    }

    @Benchmark
    public PathResult aStar(Graphs g) {
        return new AStarAlgorithm(g.source, g.target, g.heuristic).execute(g.graph);
    }

    @Benchmark
    public List<String> bfs(Graphs g) {
        return new BfsAlgorithm(g.source).execute(g.graph);
    }

    @Benchmark
    public List<String> dfs(Graphs g) {
        return new DfsAlgorithm(g.source).execute(g.graph);
    }

    @Benchmark
    public Map<String, Double> pageRank(Graphs g) {
        return new PageRankAlgorithm(0.85, 100, 1e-6).execute(g.graph);
    }

    @Benchmark
    public Map<String, String> louvain(Graphs g) {
        return new LouvainAlgorithm().execute(g.graph);
    }

    @Benchmark
    public Map<String, Double> closeness(SmallGraph g) {
        return new ClosenessCentralityAlgorithm().execute(g.graph);
    }

    @Benchmark
    public Map<String, Double> betweenness(SmallGraph g) {
        return new BetweennessCentralityAlgorithm(true).execute(g.graph);
    }
}
