package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Edge;
import com.graphanalytics.domain.Node;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class LouvainAlgorithmTest {

    @Test
    void splitsTwoDirectedCyclesJoinedByOneEdge() {
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        for (String id : List.of("A", "B", "C", "D", "E", "F")) graph.addNode(new Node(id));
        graph.addEdge("A", "B", 1); graph.addEdge("B", "C", 1); graph.addEdge("C", "A", 1);
        graph.addEdge("D", "E", 1); graph.addEdge("E", "F", 1); graph.addEdge("F", "D", 1);
        graph.addEdge("C", "D", 1);

        Map<String, String> c = new LouvainAlgorithm().execute(graph);

        assertEquals(c.get("A"), c.get("B"));
        assertEquals(c.get("A"), c.get("C"));
        assertEquals(c.get("D"), c.get("E"));
        assertEquals(c.get("D"), c.get("F"));
        assertNotEquals(c.get("A"), c.get("D"));
    }

    @Test
    void directedResultIsALocalOptimumOfDirectedModularity() {
        for (long seed = 1; seed <= 30; seed++) {
            AdjacencyListGraph graph = randomGraph(true, 14, 30, false, seed);
            assertLocalOptimum(graph, new LouvainAlgorithm().execute(graph), "directed seed " + seed);
        }
    }

    @Test
    void undirectedResultWithSelfLoopsIsALocalOptimum() {
        for (long seed = 1; seed <= 30; seed++) {
            AdjacencyListGraph graph = randomGraph(false, 14, 24, true, seed);
            assertLocalOptimum(graph, new LouvainAlgorithm().execute(graph), "undirected seed " + seed);
        }
    }

    @Test
    void sameGraphGivesSameCommunitiesWhateverTheInsertionOrder() {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 40; i++) ids.add("N" + i);
        int[][] edges = new int[80][];
        Random rand = new Random(7);
        for (int i = 0; i < edges.length; i++) edges[i] = new int[]{rand.nextInt(40), rand.nextInt(40)};

        Map<String, String> first = null;
        for (long shuffle = 0; shuffle < 5; shuffle++) {
            List<String> order = new ArrayList<>(ids);
            Collections.shuffle(order, new Random(shuffle));
            AdjacencyListGraph graph = new AdjacencyListGraph(false);
            order.forEach(id -> graph.addNode(new Node(id)));
            for (int[] e : edges) {
                if (e[0] != e[1]) graph.addUndirectedEdge("N" + e[0], "N" + e[1], 1.0);
            }
            Map<String, String> result = new LouvainAlgorithm().execute(graph);
            if (first == null) first = result;
            else assertEquals(first, result, "insertion order " + shuffle);
        }
    }

    @Test
    void sameGraphGivesSameCommunitiesWhateverTheEdgeOrder() {
        // Unweighted graphs are full of exact ties between candidate communities.
        for (boolean directed : new boolean[]{false, true}) {
            for (long graphSeed = 1; graphSeed <= 10; graphSeed++) {
                Random rand = new Random(graphSeed);
                List<int[]> edges = new ArrayList<>();
                for (int i = 0; i < 40; i++) {
                    int a = rand.nextInt(20), b = rand.nextInt(20);
                    if (a != b) edges.add(new int[]{a, b});
                }

                Map<String, String> first = null;
                for (long shuffle = 0; shuffle < 6; shuffle++) {
                    List<int[]> order = new ArrayList<>(edges);
                    Collections.shuffle(order, new Random(shuffle));
                    AdjacencyListGraph graph = new AdjacencyListGraph(directed);
                    for (int i = 0; i < 20; i++) graph.addNode(new Node("N" + i));
                    for (int[] e : order) {
                        if (directed) graph.addEdge("N" + e[0], "N" + e[1], 1.0);
                        else graph.addUndirectedEdge("N" + e[0], "N" + e[1], 1.0);
                    }
                    Map<String, String> result = new LouvainAlgorithm().execute(graph);
                    if (first == null) first = result;
                    else assertEquals(first, result,
                            (directed ? "directed" : "undirected") + " graph " + graphSeed + ", edge order " + shuffle);
                }
            }
        }
    }

    @Test
    void emptyAndEdgelessGraphsKeepEveryNodeAlone() {
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        assertEquals(Map.of("A", "A", "B", "B"), new LouvainAlgorithm().execute(graph));
    }

    // ---------- helpers ----------

    private static AdjacencyListGraph randomGraph(boolean directed, int n, int m, boolean selfLoops, long seed) {
        Random rand = new Random(seed);
        AdjacencyListGraph graph = new AdjacencyListGraph(directed);
        for (int i = 0; i < n; i++) graph.addNode(new Node("N" + i));
        for (int i = 0; i < m; i++) {
            String a = "N" + rand.nextInt(n);
            String b = selfLoops && rand.nextInt(5) == 0 ? a : "N" + rand.nextInt(n);
            if (a.equals(b) && !selfLoops) continue;
            double w = 0.5 + rand.nextInt(10) / 2.0;
            if (directed) graph.addEdge(a, b, w);
            else graph.addUndirectedEdge(a, b, w);
        }
        return graph;
    }

    /** Modularity (resolution 1), counting each stored adjacency entry; self-loops included. */
    static double modularity(AdjacencyListGraph graph, Map<String, String> comm) {
        Map<String, Double> kOut = new HashMap<>(), kIn = new HashMap<>();
        double total = 0, inside = 0;
        for (Node node : graph.getNodes()) {
            for (Edge e : graph.getEdges(node.getId())) {
                String s = e.getSource().getId(), t = e.getTarget().getId();
                add(kOut, s, e.getWeight());
                add(kIn, t, e.getWeight());
                total += e.getWeight();
                if (comm.get(s).equals(comm.get(t))) inside += e.getWeight();
            }
        }
        if (total == 0) return 0;
        Map<String, Double> sumOut = new HashMap<>(), sumIn = new HashMap<>();
        for (Node node : graph.getNodes()) {
            String c = comm.get(node.getId());
            add(sumOut, c, kOut.getOrDefault(node.getId(), 0.0));
            add(sumIn, c, kIn.getOrDefault(node.getId(), 0.0));
        }
        // Undirected entries are stored both ways, so total = 2m and kOut = kIn = degree:
        // both cases reduce to inside/total - sum(out_c * in_c) / total^2.
        double expected = 0;
        for (String c : sumOut.keySet()) expected += sumOut.get(c) * sumIn.getOrDefault(c, 0.0);
        return inside / total - expected / (total * total);
    }

    private static void add(Map<String, Double> map, String key, double delta) {
        map.put(key, map.getOrDefault(key, 0.0) + delta);
    }

    private static void assertLocalOptimum(AdjacencyListGraph graph, Map<String, String> comm, String label) {
        double q = modularity(graph, comm);
        for (Node node : graph.getNodes()) {
            String id = node.getId();
            Set<String> neighbourComms = new HashSet<>();
            for (Edge e : graph.getEdges(id)) neighbourComms.add(comm.get(e.getTarget().getId()));
            for (Edge e : graph.getIncomingEdges(id)) neighbourComms.add(comm.get(e.getSource().getId()));
            neighbourComms.add(id + "#alone");
            for (String target : neighbourComms) {
                if (target.equals(comm.get(id))) continue;
                Map<String, String> moved = new HashMap<>(comm);
                moved.put(id, target);
                double gain = modularity(graph, moved) - q;
                assertTrue(gain <= 1e-9, label + ": moving " + id + " to " + target + " gains " + gain);
            }
        }
    }
}
