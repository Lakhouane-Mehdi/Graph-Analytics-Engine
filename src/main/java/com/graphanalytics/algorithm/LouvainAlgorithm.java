package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Edge;
import com.graphanalytics.domain.Node;

import java.util.*;

/**
 * Local-moving phase of the Louvain algorithm (no aggregation into super-nodes).
 * Returns a mapping of node id to community id; each community is named after its smallest node id.
 *
 * <p>Undirected graphs use Newman's modularity; directed graphs use the Leicht–Newman
 * directed modularity, which looks at outgoing and incoming weights separately.
 * Self-loops count toward a node's degree but not as a link to its community.
 *
 * <p>Results are deterministic: nodes are visited in id order, near-equal gains go to the
 * smallest community id, and moves smaller than a tiny threshold are ignored, so the same
 * graph gives the same communities whatever order its nodes and edges were added in.
 */
public class LouvainAlgorithm implements GraphAlgorithm<Map<String, String>> {

    /** Gains smaller than this (relative to the total weight) are treated as rounding noise. */
    private static final double EPSILON = 1e-9;

    /** Internal name for a community a node starts on its own mid-run; never a valid node id clash. */
    private static final String SINGLETON_PREFIX = "\u0000solo-";

    private final double resolution;
    private final int maxIterations;

    public LouvainAlgorithm(double resolution, int maxIterations) {
        this.resolution = resolution;
        this.maxIterations = maxIterations;
    }

    public LouvainAlgorithm() {
        this(1.0, 100);
    }

    @Override
    public Map<String, String> execute(AdjacencyListGraph graph) {
        boolean directed = graph.isDirected();

        List<String> nodeIds = new ArrayList<>();
        for (Node node : graph.getNodes()) {
            nodeIds.add(node.getId());
        }
        Collections.sort(nodeIds);

        Map<String, String> communities = new HashMap<>();
        // Undirected: kOut is the degree and kIn is unused.
        Map<String, Double> kOut = new HashMap<>();
        Map<String, Double> kIn = new HashMap<>();
        // Per community: sum of kOut (and of kIn when directed) over its members.
        Map<String, Double> totOut = new HashMap<>();
        Map<String, Double> totIn = new HashMap<>();

        double total = 0.0; // sum of all adjacency entries
        for (String id : nodeIds) {
            communities.put(id, id);
            double out = sumWeights(graph.getEdges(id));
            double in = directed ? sumWeights(graph.getIncomingEdges(id)) : 0.0;
            kOut.put(id, out);
            kIn.put(id, in);
            totOut.put(id, out);
            totIn.put(id, in);
            total += out;
        }

        // m: total edge weight. Undirected edges are stored in both directions.
        double m = directed ? total : total / 2.0;
        if (m == 0) {
            return communities;
        }
        double threshold = EPSILON * Math.max(1.0, m);

        boolean improvement = true;
        int iter = 0;
        int nextSingleton = 0;

        while (improvement && iter < maxIterations) {
            improvement = false;
            iter++;

            for (String nodeId : nodeIds) {
                String currentComm = communities.get(nodeId);
                double out = kOut.get(nodeId);
                double in = kIn.get(nodeId);

                // Take the node out of its community.
                add(totOut, currentComm, -out);
                add(totIn, currentComm, -in);

                // Weight between the node and each neighbouring community, self-loops excluded.
                Map<String, Double> linkWeights = new HashMap<>();
                addLinks(linkWeights, graph.getEdges(nodeId), nodeId, communities, true);
                if (directed) {
                    addLinks(linkWeights, graph.getIncomingEdges(nodeId), nodeId, communities, false);
                }

                double stayScore = score(linkWeights.getOrDefault(currentComm, 0.0),
                        currentComm, out, in, totOut, totIn, m, directed);

                // Gain of each move relative to staying put.
                Map<String, Double> gains = new HashMap<>();
                double maxGain = 0.0;
                for (Map.Entry<String, Double> entry : linkWeights.entrySet()) {
                    String candidate = entry.getKey();
                    if (candidate.equals(currentComm)) continue;
                    double gain = score(entry.getValue(), candidate, out, in, totOut, totIn, m, directed) - stayScore;
                    gains.put(candidate, gain);
                    maxGain = Math.max(maxGain, gain);
                }

                // Staying wins unless a move is clearly better. Among moves within the threshold
                // of the best, take the smallest community id, so ties don't depend on edge order.
                String bestComm = currentComm;
                double bestGain = 0.0;
                if (maxGain > threshold) {
                    for (Map.Entry<String, Double> entry : gains.entrySet()) {
                        if (entry.getValue() >= maxGain - threshold
                                && (bestComm.equals(currentComm) || entry.getKey().compareTo(bestComm) < 0)) {
                            bestComm = entry.getKey();
                            bestGain = entry.getValue();
                        }
                    }
                }

                // Being on its own scores 0; take it if that is clearly better than the choice so far.
                if (-stayScore > bestGain + threshold) {
                    bestComm = SINGLETON_PREFIX + (nextSingleton++);
                }

                add(totOut, bestComm, out);
                add(totIn, bestComm, in);
                if (!bestComm.equals(currentComm)) {
                    communities.put(nodeId, bestComm);
                    improvement = true;
                }
            }
        }

        return labelBySmallestMember(nodeIds, communities);
    }

    /** Names each community after its smallest node id, so labels don't depend on how it formed. */
    private static Map<String, String> labelBySmallestMember(List<String> sortedIds, Map<String, String> communities) {
        Map<String, String> label = new HashMap<>();
        Map<String, String> result = new HashMap<>();
        for (String id : sortedIds) {
            String name = label.computeIfAbsent(communities.get(id), c -> id);
            result.put(id, name);
        }
        return result;
    }

    /**
     * Modularity gain (times m) of putting a lone node into a community, given the weight
     * linking it to that community.
     * Undirected: w - γ·tot·k / 2m.  Directed: w - γ·(kOut·totIn + kIn·totOut) / m.
     */
    private double score(double linkWeight, String comm, double out, double in,
                         Map<String, Double> totOut, Map<String, Double> totIn,
                         double m, boolean directed) {
        double tOut = totOut.getOrDefault(comm, 0.0);
        if (!directed) {
            return linkWeight - resolution * tOut * out / (2 * m);
        }
        double tIn = totIn.getOrDefault(comm, 0.0);
        return linkWeight - resolution * (out * tIn + in * tOut) / m;
    }

    private static void addLinks(Map<String, Double> linkWeights, List<Edge> edges, String nodeId,
                                 Map<String, String> communities, boolean outgoing) {
        for (Edge e : edges) {
            String other = outgoing ? e.getTarget().getId() : e.getSource().getId();
            if (other.equals(nodeId)) continue; // self-loop: counts toward k and m, not as a link
            add(linkWeights, communities.get(other), e.getWeight());
        }
    }

    private static void add(Map<String, Double> map, String key, double delta) {
        map.put(key, map.getOrDefault(key, 0.0) + delta);
    }

    private static double sumWeights(List<Edge> edges) {
        double sum = 0.0;
        for (Edge e : edges) {
            sum += e.getWeight();
        }
        return sum;
    }
}
