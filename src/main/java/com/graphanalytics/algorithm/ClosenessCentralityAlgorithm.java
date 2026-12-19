package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Edge;

import java.util.*;

/**
 * Closeness centrality with the Wasserman–Faust correction, so graphs that are
 * not fully connected still get meaningful scores:
 *
 * <pre>  C(u) = (r / (n - 1)) * (r / sum of distances to the r reachable nodes)</pre>
 *
 * For a connected graph r = n - 1 and this is the classic (n - 1) / sum.
 * A node that reaches nothing scores 0. Distances follow outgoing edges.
 */
public class ClosenessCentralityAlgorithm implements GraphAlgorithm<Map<String, Double>> {

    @Override
    public Map<String, Double> execute(AdjacencyListGraph graph) {
        Map<String, Double> centralityScores = new HashMap<>();
        long n = graph.getNodeCount();

        if (n <= 1) {
            graph.getNodes().forEach(node -> centralityScores.put(node.getId(), 0.0));
            return centralityScores;
        }

        for (var sourceNode : graph.getNodes()) {
            String sourceId = sourceNode.getId();
            Reach reach = shortestPathsFrom(graph, sourceId);
            centralityScores.put(sourceId, score(reach, n));
        }

        return centralityScores;
    }

    private static double score(Reach reach, long n) {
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

    private Reach shortestPathsFrom(AdjacencyListGraph graph, String sourceId) {
        Map<String, Double> distances = new HashMap<>();
        PriorityQueue<NodeDistance> pq = new PriorityQueue<>(Comparator.comparingDouble(nd -> nd.distance));

        distances.put(sourceId, 0.0);
        pq.add(new NodeDistance(sourceId, 0.0));

        Set<String> visited = new HashSet<>();
        int count = 0;
        double sum = 0;

        while (!pq.isEmpty()) {
            NodeDistance current = pq.poll();
            String currentId = current.nodeId;

            if (!visited.add(currentId)) {
                continue;
            }
            if (!currentId.equals(sourceId)) {
                count++;
                sum += current.distance;
            }

            for (Edge edge : graph.getEdges(currentId)) {
                String neighborId = edge.getTarget().getId();
                if (visited.contains(neighborId)) {
                    continue;
                }

                double newDist = current.distance + edge.getWeight();
                if (newDist < distances.getOrDefault(neighborId, Double.POSITIVE_INFINITY)) {
                    distances.put(neighborId, newDist);
                    pq.add(new NodeDistance(neighborId, newDist));
                }
            }
        }
        return new Reach(count, sum);
    }

    private static class NodeDistance {
        String nodeId;
        double distance;

        public NodeDistance(String nodeId, double distance) {
            this.nodeId = nodeId;
            this.distance = distance;
        }
    }
}
