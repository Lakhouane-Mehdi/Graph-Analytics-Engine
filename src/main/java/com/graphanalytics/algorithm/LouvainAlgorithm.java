package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.*;

/**
 * Multi-level Louvain community detection.
 * Returns a mapping of node id to community id; each community is named after its smallest node id.
 *
 * <p>Each level runs two phases:
 * <ol>
 *   <li><b>Local moving</b>: nodes move one at a time to the neighbouring community with the
 *       largest modularity gain (or out on their own) until no move helps.</li>
 *   <li><b>Aggregation</b>: each community becomes a single node. Edges inside it become a
 *       self-loop and edges between two communities are summed, so modularity is unchanged.</li>
 * </ol>
 * Levels repeat until local moving changes nothing. Then a refinement pass lets single
 * original nodes move again (aggregation locks them into their community); if any move,
 * the whole process repeats. At the end no single node and no whole community can move
 * to a neighbouring community and raise modularity.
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

    /**
     * Safety cap on refine-and-aggregate rounds. Every move raises modularity by more than the
     * threshold, so this is never reached in practice.
     */
    private static final int MAX_ROUNDS = 100;

    private final double resolution;
    private final int maxIterations;
    private final Deadline deadline;

    /**
     * @param resolution    γ in the modularity formula; above 1 favours smaller communities
     * @param maxIterations most local-moving passes over all nodes per level
     */
    public LouvainAlgorithm(double resolution, int maxIterations) {
        this(resolution, maxIterations, Deadline.NONE);
    }

    /** Checks the deadline every 1024 nodes during local moving. */
    public LouvainAlgorithm(double resolution, int maxIterations, Deadline deadline) {
        this.resolution = resolution;
        this.maxIterations = maxIterations;
        this.deadline = deadline;
    }

    public LouvainAlgorithm() {
        this(1.0, 100);
    }

    @Override
    public Map<String, String> execute(AdjacencyListGraph graph) {
        GraphSnapshot snapshot = graph.snapshot();
        List<String> ids = new ArrayList<>(Arrays.asList(snapshot.ids));
        Collections.sort(ids);

        Level base = Level.from(snapshot, ids);
        // membership[i]: the community of original node i, numbered 0..count-1
        int[] membership = singletons(base.n);

        if (base.m > 0) {
            for (int round = 0; round < MAX_ROUNDS; round++) {
                multiLevel(base, membership);

                // Refinement: after aggregation a single node can't leave its community, so let
                // the original nodes move once more, starting from the result.
                int[] refined = membership.clone();
                if (!localMoving(base, refined)) {
                    break;
                }
                renumber(refined);
                membership = refined;
            }
        }

        // Name each community after its smallest member (ids are sorted, so the first one seen).
        Map<Integer, String> names = new HashMap<>();
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            result.put(id, names.computeIfAbsent(membership[i], c -> id));
        }
        return result;
    }

    /**
     * Aggregates the base graph by the current partition, then alternates local moving and
     * aggregation until local moving changes nothing. Updates membership in place.
     */
    private void multiLevel(Level base, int[] membership) {
        int count = 0;
        for (int c : membership) {
            count = Math.max(count, c + 1);
        }
        Level level = base.aggregate(membership, count);
        while (true) {
            int[] community = singletons(level.n);
            if (!localMoving(level, community)) {
                return;
            }
            int next = renumber(community);
            for (int i = 0; i < membership.length; i++) {
                membership[i] = community[membership[i]];
            }
            if (next == level.n) {
                return; // nothing to merge
            }
            level = level.aggregate(community, next);
        }
    }

    private static int[] singletons(int n) {
        int[] community = new int[n];
        for (int i = 0; i < n; i++) {
            community[i] = i;
        }
        return community;
    }

    // ---------- Phase 1: local moving ----------

    /**
     * Moves nodes of g between communities, starting from the partition in community[]
     * (ids in 0..n-1), and returns whether any node moved.
     */
    private boolean localMoving(Level g, int[] community) {
        int n = g.n;
        double[] totOut = new double[n];
        double[] totIn = new double[n];
        int[] size = new int[n];
        for (int i = 0; i < n; i++) {
            totOut[community[i]] += g.kOut[i];
            totIn[community[i]] += g.kIn[i];
            size[community[i]]++;
        }
        TreeSet<Integer> empty = new TreeSet<>();
        for (int c = 0; c < n; c++) {
            if (size[c] == 0) {
                empty.add(c);
            }
        }

        double threshold = EPSILON * Math.max(1.0, g.m);
        double[] link = new double[n];       // weight from the node to each community
        int[] touched = new int[n];          // communities with link > 0 for this node
        boolean[] isTouched = new boolean[n];
        boolean anyMove = false;

        for (int pass = 0; pass < maxIterations; pass++) {
            boolean improvement = false;

            for (int node = 0; node < n; node++) {
                if ((node & 1023) == 0) {
                    deadline.check();
                }
                int current = community[node];
                double out = g.kOut[node];
                double in = g.kIn[node];

                // Take the node out of its community.
                totOut[current] -= out;
                totIn[current] -= in;
                if (--size[current] == 0) {
                    empty.add(current);
                }

                // Weight between the node and each neighbouring community, self-loops excluded.
                int touchedCount = 0;
                touchedCount = gatherLinks(g.outStart, g.outTarget, g.outWeight, node, community,
                        link, touched, isTouched, touchedCount);
                if (g.directed) {
                    touchedCount = gatherLinks(g.inStart, g.inSource, g.inWeight, node, community,
                            link, touched, isTouched, touchedCount);
                }

                double stayScore = score(link[current], current, out, in, totOut, totIn, g);

                // Gain of each move relative to staying put.
                double maxGain = 0.0;
                for (int t = 0; t < touchedCount; t++) {
                    int c = touched[t];
                    if (c == current) continue;
                    maxGain = Math.max(maxGain, score(link[c], c, out, in, totOut, totIn, g) - stayScore);
                }

                // Staying wins unless a move is clearly better. Among moves within the threshold
                // of the best, take the smallest community id, so ties don't depend on edge order.
                int best = current;
                double bestGain = 0.0;
                if (maxGain > threshold) {
                    for (int t = 0; t < touchedCount; t++) {
                        int c = touched[t];
                        if (c == current) continue;
                        double gain = score(link[c], c, out, in, totOut, totIn, g) - stayScore;
                        if (gain >= maxGain - threshold && (best == current || c < best)) {
                            best = c;
                            bestGain = gain;
                        }
                    }
                }

                // Being on its own scores 0; take it if that is clearly better than the choice so far.
                // (A node already alone scores 0 for staying, so this never fires for it.)
                if (-stayScore > bestGain + threshold) {
                    best = empty.first();
                }

                for (int t = 0; t < touchedCount; t++) {
                    link[touched[t]] = 0.0;
                    isTouched[touched[t]] = false;
                }

                totOut[best] += out;
                totIn[best] += in;
                if (size[best]++ == 0) {
                    empty.remove(best);
                }
                if (best != current) {
                    community[node] = best;
                    improvement = true;
                    anyMove = true;
                }
            }

            if (!improvement) {
                break;
            }
        }
        return anyMove;
    }

    private static int gatherLinks(int[] start, int[] other, double[] weight, int node, int[] community,
                                   double[] link, int[] touched, boolean[] isTouched, int touchedCount) {
        for (int e = start[node]; e < start[node + 1]; e++) {
            int neighbour = other[e];
            if (neighbour == node) continue; // self-loop: counts toward k and m, not as a link
            int c = community[neighbour];
            if (!isTouched[c]) {
                isTouched[c] = true;
                touched[touchedCount++] = c;
            }
            link[c] += weight[e];
        }
        return touchedCount;
    }

    /**
     * Modularity gain (times m) of putting a lone node into a community, given the weight
     * linking it to that community.
     * Undirected: w - γ·tot·k / 2m.  Directed: w - γ·(kOut·totIn + kIn·totOut) / m.
     */
    private double score(double linkWeight, int c, double out, double in,
                         double[] totOut, double[] totIn, Level g) {
        if (!g.directed) {
            return linkWeight - resolution * totOut[c] * out / (2 * g.m);
        }
        return linkWeight - resolution * (out * totIn[c] + in * totOut[c]) / g.m;
    }

    /**
     * Renumbers communities to 0..count-1 in order of their smallest member, so the next level's
     * node order (and with it every tie-break) depends only on the graph. Returns count.
     */
    private static int renumber(int[] community) {
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < community.length; i++) {
            Integer next = map.size();
            Integer id = map.putIfAbsent(community[i], next);
            community[i] = id == null ? next : id;
        }
        return map.size();
    }

    // ---------- Phase 2: one level of the graph, in compressed sparse rows ----------

    /**
     * Weighted graph over nodes 0..n-1. Undirected graphs store every edge in both directions
     * (a self-loop of weight w as two entries, i.e. 2w), matching {@link AdjacencyListGraph}.
     */
    private static final class Level {
        final boolean directed;
        final int n;
        final int[] outStart, outTarget;
        final double[] outWeight;
        final int[] inStart, inSource;   // directed only
        final double[] inWeight;         // directed only
        final double[] kOut, kIn;        // undirected: kOut is the degree and kIn is 0
        final double m;                  // total edge weight

        private Level(boolean directed, int n, List<Map<Integer, Double>> out) {
            this.directed = directed;
            this.n = n;
            this.kOut = new double[n];
            this.kIn = new double[n];

            outStart = new int[n + 1];
            int entries = 0;
            for (int i = 0; i < n; i++) {
                outStart[i] = entries;
                entries += out.get(i).size();
            }
            outStart[n] = entries;
            outTarget = new int[entries];
            outWeight = new double[entries];

            double total = 0;
            int[] inCount = new int[n];
            for (int i = 0; i < n; i++) {
                int e = outStart[i];
                for (Map.Entry<Integer, Double> edge : out.get(i).entrySet()) {
                    outTarget[e] = edge.getKey();
                    outWeight[e] = edge.getValue();
                    kOut[i] += edge.getValue();
                    total += edge.getValue();
                    inCount[edge.getKey()]++;
                    e++;
                }
            }
            m = directed ? total : total / 2.0;

            if (directed) {
                inStart = new int[n + 1];
                for (int i = 0; i < n; i++) {
                    inStart[i + 1] = inStart[i] + inCount[i];
                }
                inSource = new int[entries];
                inWeight = new double[entries];
                int[] fill = Arrays.copyOf(inStart, n);
                for (int i = 0; i < n; i++) {
                    for (int e = outStart[i]; e < outStart[i + 1]; e++) {
                        int j = outTarget[e];
                        inSource[fill[j]] = i;
                        inWeight[fill[j]++] = outWeight[e];
                        kIn[j] += outWeight[e];
                    }
                }
            } else {
                inStart = null;
                inSource = null;
                inWeight = null;
            }
        }

        /** Builds level 0 from a snapshot, with nodes renumbered in sorted-id order. */
        static Level from(GraphSnapshot g, List<String> sortedIds) {
            int[] rank = new int[g.n]; // snapshot index -> position in sortedIds
            for (int i = 0; i < sortedIds.size(); i++) {
                rank[g.indexOf(sortedIds.get(i))] = i;
            }
            List<Map<Integer, Double>> out = new ArrayList<>();
            for (int i = 0; i < g.n; i++) {
                out.add(new TreeMap<>());
            }
            for (int v = 0; v < g.n; v++) {
                Map<Integer, Double> row = out.get(rank[v]);
                for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                    add(row, rank[g.outTarget[e]], g.outWeight[e]);
                }
            }
            return new Level(g.directed, g.n, out);
        }

        /** Collapses each community into one node, summing the weights between communities. */
        Level aggregate(int[] community, int count) {
            List<Map<Integer, Double>> out = new ArrayList<>();
            for (int c = 0; c < count; c++) {
                out.add(new TreeMap<>());
            }
            for (int i = 0; i < n; i++) {
                Map<Integer, Double> row = out.get(community[i]);
                for (int e = outStart[i]; e < outStart[i + 1]; e++) {
                    add(row, community[outTarget[e]], outWeight[e]);
                }
            }
            return new Level(directed, count, out);
        }

        private static void add(Map<Integer, Double> row, int key, double weight) {
            row.put(key, row.getOrDefault(key, 0.0) + weight);
        }
    }
}
