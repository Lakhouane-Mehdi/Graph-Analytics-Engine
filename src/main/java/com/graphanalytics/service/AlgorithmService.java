package com.graphanalytics.service;

import com.graphanalytics.algorithm.*;
import com.graphanalytics.domain.GraphSnapshot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Runs algorithms: one snapshot per request, checked, then run. PageRank, Louvain, closeness
 * and betweenness go through the gate (time limit and concurrency cap); shortest paths and
 * traversals are single passes and run directly.
 */
@Service
public class AlgorithmService {

    private final GraphRegistry registry;
    private final AlgorithmGate gate;

    @Autowired
    public AlgorithmService(GraphRegistry registry,
                            @Value("${app.algorithms.time-limit:30s}") Duration timeLimit,
                            @Value("${app.algorithms.max-concurrent:2}") int maxConcurrent,
                            @Value("${app.algorithms.queue-wait:5s}") Duration queueWait) {
        this(registry, new AlgorithmGate(timeLimit, maxConcurrent, queueWait));
    }

    AlgorithmService(GraphRegistry registry, AlgorithmGate gate) {
        this.registry = registry;
        this.gate = gate;
    }

    /** One frozen copy per request: it is checked and then run on, with nothing in between. */
    private GraphSnapshot snapshotOf(String graphId) {
        GraphSnapshot g = registry.getOrThrow(graphId).snapshot();
        GraphValidator.validateNotEmpty(g);
        return g;
    }

    /** Same, for algorithms that need non-negative weights (Dijkstra distances, modularity). */
    private GraphSnapshot nonNegativeSnapshotOf(String graphId) {
        GraphSnapshot g = snapshotOf(graphId);
        GraphValidator.validateNoNegativeWeights(g);
        return g;
    }

    public Map<String, Double> runPageRank(String graphId, Double dampingFactor, Integer maxIterations) {
        GraphSnapshot g = snapshotOf(graphId);
        double damping = dampingFactor != null ? dampingFactor : 0.85;
        int iterations = maxIterations != null ? maxIterations : 100;
        return gate.run(deadline -> new PageRankAlgorithm(damping, iterations, 1e-6, deadline).execute(g));
    }

    public PathResult runDijkstra(String graphId, String sourceId, String targetId) {
        return new DijkstraAlgorithm(sourceId, targetId).execute(nonNegativeSnapshotOf(graphId));
    }

    public PathResult runAStar(String graphId, String sourceId, String targetId) {
        GraphSnapshot g = nonNegativeSnapshotOf(graphId);
        return new AStarAlgorithm(sourceId, targetId, EuclideanHeuristic.admissibleFor(g)).execute(g);
    }

    public Map<String, String> runLouvain(String graphId) {
        GraphSnapshot g = nonNegativeSnapshotOf(graphId);
        return gate.run(deadline -> new LouvainAlgorithm(1.0, 100, deadline).execute(g));
    }

    public List<String> runBfs(String graphId, String sourceId) {
        return new BfsAlgorithm(sourceId).execute(snapshotOf(graphId));
    }

    public List<String> runDfs(String graphId, String sourceId) {
        return new DfsAlgorithm(sourceId).execute(snapshotOf(graphId));
    }

    public Map<String, Double> runClosenessCentrality(String graphId) {
        GraphSnapshot g = nonNegativeSnapshotOf(graphId);
        return gate.run(deadline -> new ClosenessCentralityAlgorithm(deadline).execute(g));
    }

    public Map<String, Double> runBetweennessCentrality(String graphId, boolean isWeighted) {
        GraphSnapshot g = isWeighted ? nonNegativeSnapshotOf(graphId) : snapshotOf(graphId);
        return gate.run(deadline -> new BetweennessCentralityAlgorithm(isWeighted, deadline).execute(g));
    }
}
