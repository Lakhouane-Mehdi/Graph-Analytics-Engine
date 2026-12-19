package com.graphanalytics.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only copy of a graph in compressed sparse rows, for algorithms.
 *
 * <p>Nodes are numbered 0..n-1 in insertion order. The outgoing edges of node i are
 * {@code outTarget[k]} / {@code outWeight[k]} for {@code outStart[i] <= k < outStart[i + 1]},
 * in the order they were added; incoming edges work the same way with {@code inSource}.
 * Undirected graphs store each edge in both directions, so their incoming arrays are the
 * outgoing ones.
 *
 * <p>Taking a snapshot copies the graph once under its read lock, so an algorithm sees one
 * consistent graph even if the API changes it meanwhile.
 */
public final class GraphSnapshot {

    public final boolean directed;
    public final int n;
    public final String[] ids;
    public final Node[] nodes;
    public final int[] outStart;
    public final int[] outTarget;
    public final double[] outWeight;
    public final int[] inStart;
    public final int[] inSource;
    public final double[] inWeight;

    private final Map<String, Integer> index;

    GraphSnapshot(boolean directed, List<Node> liveNodes, int[] outStart, int[] outTarget, double[] outWeight,
                  int[] inStart, int[] inSource, double[] inWeight) {
        this.directed = directed;
        this.n = liveNodes.size();
        this.nodes = liveNodes.toArray(new Node[0]);
        this.ids = new String[n];
        this.index = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            ids[i] = nodes[i].getId();
            index.put(ids[i], i);
        }
        this.outStart = outStart;
        this.outTarget = outTarget;
        this.outWeight = outWeight;
        this.inStart = inStart;
        this.inSource = inSource;
        this.inWeight = inWeight;
    }

    /** Index of the node with this id, or -1 if there is none. */
    public int indexOf(String id) {
        Integer i = index.get(id);
        return i == null ? -1 : i;
    }

    public int outDegree(int node) {
        return outStart[node + 1] - outStart[node];
    }

    /** Number of stored adjacency entries (an undirected edge counts twice). */
    public int entryCount() {
        return outTarget.length;
    }
}
