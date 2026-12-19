package com.graphanalytics.domain;

import java.util.*;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Adjacency-list graph stored in primitive arrays.
 *
 * <p>Each node gets a dense index. Its outgoing edges live in two growable arrays, one of
 * target indexes and one of weights: 12 bytes per stored edge, with no object per edge.
 * Directed graphs keep the same for incoming edges. Undirected graphs store every edge in both
 * directions, so the outgoing arrays already are the incoming ones and nothing else is kept.
 *
 * <p>{@link #getEdges} and {@link #getIncomingEdges} still return {@link Edge} objects, built
 * on request, for the API and for simple callers. Algorithms should use {@link #snapshot()}.
 *
 * <p>All access goes through a read/write lock, so API threads and algorithm threads can share
 * one graph.
 */
public class AdjacencyListGraph implements Graph {

    private static final int[] NO_INTS = new int[0];
    private static final double[] NO_DOUBLES = new double[0];

    private final boolean isDirected;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    private final Map<String, Integer> index = new HashMap<>();
    /** By index; null once a node is removed (indexes are never reused). */
    private final List<Node> nodes = new ArrayList<>();
    private int liveNodes;

    private final EdgeLists out = new EdgeLists();
    /** Directed graphs only. */
    private final EdgeLists in = new EdgeLists();

    public AdjacencyListGraph(boolean isDirected) {
        this.isDirected = isDirected;
    }

    // ---------- writes ----------

    @Override
    public void addNode(Node node) {
        lock.writeLock().lock();
        try {
            if (index.containsKey(node.getId())) {
                return;
            }
            index.put(node.getId(), nodes.size());
            nodes.add(node);
            out.addNode();
            if (isDirected) {
                in.addNode();
            }
            liveNodes++;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Adds a one-way edge. In an undirected graph there is no such thing, so this adds the edge
     * in both directions, like {@link #addUndirectedEdge}.
     */
    @Override
    public void addEdge(String sourceId, String targetId, double weight) {
        lock.writeLock().lock();
        try {
            int s = indexOrThrow(sourceId);
            int t = indexOrThrow(targetId);
            if (isDirected) {
                out.add(s, t, weight);
                in.add(t, s, weight);
            } else {
                out.add(s, t, weight);
                out.add(t, s, weight);
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public void addUndirectedEdge(String sourceId, String targetId, double weight) {
        lock.writeLock().lock();
        try {
            int s = indexOrThrow(sourceId);
            int t = indexOrThrow(targetId);
            out.add(s, t, weight);
            out.add(t, s, weight);
            if (isDirected) {
                in.add(t, s, weight);
                in.add(s, t, weight);
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public boolean removeNode(String nodeId) {
        lock.writeLock().lock();
        try {
            Integer i = index.remove(nodeId);
            if (i == null) {
                return false;
            }
            if (isDirected) {
                // Only the nodes that point here or are pointed at need cleaning.
                for (int k = 0; k < out.size[i]; k++) in.removeAll(out.target[i][k], i);
                for (int k = 0; k < in.size[i]; k++) out.removeAll(in.target[i][k], i);
                in.clear(i);
            } else {
                for (int k = 0; k < out.size[i]; k++) {
                    int other = out.target[i][k];
                    if (other != i) out.removeAll(other, i);
                }
            }
            out.clear(i);
            nodes.set(i, null);
            liveNodes--;
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Removes every edge from source to target (both directions in an undirected graph). */
    @Override
    public boolean removeEdge(String sourceId, String targetId) {
        lock.writeLock().lock();
        try {
            Integer s = index.get(sourceId);
            Integer t = index.get(targetId);
            if (s == null || t == null) {
                return false;
            }
            boolean removed = out.removeAll(s, t) > 0;
            if (isDirected) {
                in.removeAll(t, s);
            } else if (!s.equals(t)) {
                out.removeAll(t, s);
            }
            return removed;
        } finally {
            lock.writeLock().unlock();
        }
    }

    // ---------- reads ----------

    @Override
    public Optional<Node> getNode(String id) {
        lock.readLock().lock();
        try {
            Integer i = index.get(id);
            return i == null ? Optional.empty() : Optional.of(nodes.get(i));
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Live nodes in insertion order (a copy). */
    @Override
    public Collection<Node> getNodes() {
        lock.readLock().lock();
        try {
            List<Node> live = new ArrayList<>(liveNodes);
            for (Node node : nodes) {
                if (node != null) live.add(node);
            }
            return Collections.unmodifiableList(live);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Outgoing edges of a node, in the order they were added (a copy). */
    @Override
    public List<Edge> getEdges(String nodeId) {
        lock.readLock().lock();
        try {
            Integer i = index.get(nodeId);
            if (i == null) {
                return Collections.emptyList();
            }
            Node self = nodes.get(i);
            List<Edge> edges = new ArrayList<>(out.size[i]);
            for (int k = 0; k < out.size[i]; k++) {
                edges.add(new Edge(self, nodes.get(out.target[i][k]), out.weight[i][k]));
            }
            return Collections.unmodifiableList(edges);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Incoming edges of a node (a copy). */
    public List<Edge> getIncomingEdges(String nodeId) {
        lock.readLock().lock();
        try {
            Integer i = index.get(nodeId);
            if (i == null) {
                return Collections.emptyList();
            }
            Node self = nodes.get(i);
            EdgeLists lists = isDirected ? in : out; // undirected: incoming mirrors outgoing
            List<Edge> edges = new ArrayList<>(lists.size[i]);
            for (int k = 0; k < lists.size[i]; k++) {
                edges.add(new Edge(nodes.get(lists.target[i][k]), self, lists.weight[i][k]));
            }
            return Collections.unmodifiableList(edges);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Receives edges from {@link #forEachEdge}; returns false to stop early. */
    @FunctionalInterface
    public interface EdgeVisitor {
        boolean visit(Node source, Node target, double weight);
    }

    /**
     * Visits every edge once, in node insertion order, without copying the graph.
     * A directed edge is visited as stored. An undirected edge is stored in both directions
     * (a self-loop twice in its own list) but visited once, from the end added first.
     * The visitor runs under the read lock, so it must not modify the graph.
     */
    public void forEachEdge(EdgeVisitor visitor) {
        lock.readLock().lock();
        try {
            for (int v = 0; v < nodes.size(); v++) {
                Node source = nodes.get(v);
                if (source == null) continue;
                int selfLoops = 0;
                for (int k = 0; k < out.size[v]; k++) {
                    int w = out.target[v][k];
                    if (!isDirected) {
                        if (w < v) continue;                            // listed from w's side
                        if (w == v && selfLoops++ % 2 == 1) continue;   // second copy of a self-loop
                    }
                    if (!visitor.visit(source, nodes.get(w), out.weight[v][k])) {
                        return;
                    }
                }
            }
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public long getNodeCount() {
        lock.readLock().lock();
        try {
            return liveNodes;
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Number of stored adjacency entries (an undirected edge counts twice). */
    @Override
    public long getEdgeCount() {
        lock.readLock().lock();
        try {
            long total = 0;
            for (int i = 0; i < nodes.size(); i++) {
                total += out.size[i];
            }
            return total;
        } finally {
            lock.readLock().unlock();
        }
    }

    public boolean isDirected() {
        return isDirected;
    }

    /** A consistent, read-only copy in compressed sparse rows, for algorithms. */
    public GraphSnapshot snapshot() {
        lock.readLock().lock();
        try {
            // Live nodes get dense indexes 0..n-1 in insertion order.
            int[] dense = new int[nodes.size()];
            List<Node> live = new ArrayList<>(liveNodes);
            for (int i = 0; i < nodes.size(); i++) {
                if (nodes.get(i) != null) {
                    dense[i] = live.size();
                    live.add(nodes.get(i));
                } else {
                    dense[i] = -1;
                }
            }
            Csr outCsr = out.toCsr(nodes, dense, live.size());
            Csr inCsr = isDirected ? in.toCsr(nodes, dense, live.size()) : outCsr;
            return new GraphSnapshot(isDirected, live, outCsr.start, outCsr.other, outCsr.weight,
                    inCsr.start, inCsr.other, inCsr.weight);
        } finally {
            lock.readLock().unlock();
        }
    }

    private int indexOrThrow(String id) {
        Integer i = index.get(id);
        if (i == null) {
            throw new IllegalArgumentException("Source or target node does not exist in the graph");
        }
        return i;
    }

    private record Csr(int[] start, int[] other, double[] weight) {
    }

    /** Per-node growable arrays of (other endpoint, weight). */
    private static final class EdgeLists {
        int[][] target = new int[16][];
        double[][] weight = new double[16][];
        int[] size = new int[16];
        private int count;

        void addNode() {
            if (count == size.length) {
                int capacity = count * 2;
                target = Arrays.copyOf(target, capacity);
                weight = Arrays.copyOf(weight, capacity);
                size = Arrays.copyOf(size, capacity);
            }
            target[count] = NO_INTS;
            weight[count] = NO_DOUBLES;
            count++;
        }

        void add(int node, int other, double w) {
            int n = size[node];
            if (n == target[node].length) {
                int capacity = Math.max(4, n + (n >> 1));
                target[node] = Arrays.copyOf(target[node], capacity);
                weight[node] = Arrays.copyOf(weight[node], capacity);
            }
            target[node][n] = other;
            weight[node][n] = w;
            size[node] = n + 1;
        }

        /** Removes every entry of node pointing at other, keeping the order; returns how many. */
        int removeAll(int node, int other) {
            int kept = 0;
            int[] t = target[node];
            double[] w = weight[node];
            for (int k = 0; k < size[node]; k++) {
                if (t[k] != other) {
                    t[kept] = t[k];
                    w[kept] = w[k];
                    kept++;
                }
            }
            int removed = size[node] - kept;
            size[node] = kept;
            return removed;
        }

        void clear(int node) {
            target[node] = NO_INTS;
            weight[node] = NO_DOUBLES;
            size[node] = 0;
        }

        Csr toCsr(List<Node> nodes, int[] dense, int liveCount) {
            int[] start = new int[liveCount + 1];
            int entries = 0;
            for (int i = 0; i < nodes.size(); i++) {
                if (dense[i] >= 0) {
                    start[dense[i]] = entries;
                    entries += size[i];
                }
            }
            start[liveCount] = entries;
            int[] other = new int[entries];
            double[] w = new double[entries];
            for (int i = 0; i < nodes.size(); i++) {
                if (dense[i] < 0) continue;
                int at = start[dense[i]];
                for (int k = 0; k < size[i]; k++) {
                    other[at + k] = dense[target[i][k]];
                    w[at + k] = weight[i][k];
                }
            }
            return new Csr(start, other, w);
        }
    }
}
