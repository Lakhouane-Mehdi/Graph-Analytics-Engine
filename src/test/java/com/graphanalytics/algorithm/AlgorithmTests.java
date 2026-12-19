package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Node;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AlgorithmTests {

    @Test
    void testPageRank() {
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));

        graph.addEdge("A", "B", 1.0);
        graph.addEdge("B", "C", 1.0);
        graph.addEdge("C", "A", 1.0);

        PageRankAlgorithm pr = new PageRankAlgorithm(0.85, 100, 1e-6);
        Map<String, Double> ranks = pr.execute(graph);

        // In a simple triangle, they should have equal rank approx 0.333
        assertEquals(3, ranks.size());
        assertTrue(Math.abs(ranks.get("A") - 0.333) < 0.01);
        assertTrue(Math.abs(ranks.get("B") - 0.333) < 0.01);
        assertTrue(Math.abs(ranks.get("C") - 0.333) < 0.01);
    }

    @Test
    void testPageRankEmptyGraph() {
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        PageRankAlgorithm pr = new PageRankAlgorithm();
        Map<String, Double> ranks = pr.execute(graph);
        assertTrue(ranks.isEmpty());
    }

    @Test
    void testDijkstra() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));
        graph.addNode(new Node("D"));

        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 2.0);
        graph.addUndirectedEdge("A", "C", 4.0);
        graph.addUndirectedEdge("C", "D", 1.0);

        DijkstraAlgorithm dijkstra = new DijkstraAlgorithm("A", "D");
        PathResult result = dijkstra.execute(graph);

        assertEquals(4.0, result.getTotalCost(), 0.001);
        assertIterableEquals(List.of("A", "B", "C", "D"), result.getPathNodeIds());
    }

    @Test
    void testDijkstraUnreachable() {
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        // No edges — B is unreachable from A

        DijkstraAlgorithm dijkstra = new DijkstraAlgorithm("A", "B");
        PathResult result = dijkstra.execute(graph);

        assertTrue(result.getPathNodeIds().isEmpty());
    }

    @Test
    void testAStar() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        Node a = new Node("A"); a.addProperty("x", 0.0); a.addProperty("y", 0.0);
        Node b = new Node("B"); b.addProperty("x", 1.0); b.addProperty("y", 0.0);
        Node c = new Node("C"); c.addProperty("x", 2.0); c.addProperty("y", 0.0);

        graph.addNode(a);
        graph.addNode(b);
        graph.addNode(c);

        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);
        graph.addUndirectedEdge("A", "C", 3.0);

        AStarAlgorithm astar = new AStarAlgorithm("A", "C", new EuclideanHeuristic());
        PathResult result = astar.execute(graph);

        assertEquals(2.0, result.getTotalCost(), 0.001);
        assertIterableEquals(List.of("A", "B", "C"), result.getPathNodeIds());
    }

    @Test
    void testAStarStaysOptimalWhenCoordinatesDontMatchWeights() {
        // B is drawn far away but is cheap to reach; the direct edge A-C is short on screen but expensive.
        // An unscaled straight-line estimate would overestimate at B and return A-C (cost 5).
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        Node a = new Node("A"); a.addProperty("x", 0.0); a.addProperty("y", 0.0);
        Node b = new Node("B"); b.addProperty("x", 0.0); b.addProperty("y", 100.0);
        Node c = new Node("C"); c.addProperty("x", 10.0); c.addProperty("y", 0.0);
        graph.addNode(a);
        graph.addNode(b);
        graph.addNode(c);
        graph.addUndirectedEdge("A", "C", 5.0);
        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);

        EuclideanHeuristic heuristic = EuclideanHeuristic.admissibleFor(graph);
        PathResult result = new AStarAlgorithm("A", "C", heuristic).execute(graph);

        assertEquals(2.0, result.getTotalCost(), 0.001);
        assertIterableEquals(List.of("A", "B", "C"), result.getPathNodeIds());
        // The estimate from every node must not exceed its true remaining cost
        var g = graph.snapshot();
        assertTrue(heuristic.calculate(g, g.indexOf("A"), g.indexOf("C")) <= 2.0 + 1e-9);
        assertTrue(heuristic.calculate(g, g.indexOf("B"), g.indexOf("C")) <= 1.0 + 1e-9);
    }

    @Test
    void testAdmissibleHeuristicUsesExactScaleForDistanceWeights() {
        // Weights equal to length / 10, as the canvas creates them: scale should be 0.1
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        Node a = new Node("A"); a.addProperty("x", 0); a.addProperty("y", 0);
        Node b = new Node("B"); b.addProperty("x", 30); b.addProperty("y", 40);
        graph.addNode(a);
        graph.addNode(b);
        graph.addUndirectedEdge("A", "B", 5.0);

        EuclideanHeuristic heuristic = EuclideanHeuristic.admissibleFor(graph);

        assertEquals(0.1, heuristic.getScale(), 1e-9);
        var g = graph.snapshot();
        assertEquals(5.0, heuristic.calculate(g, g.indexOf("A"), g.indexOf("B")), 1e-9);
    }

    @Test
    void testAdmissibleHeuristicFallsBackToZeroWithoutCoordinates() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addUndirectedEdge("A", "B", 2.0);

        EuclideanHeuristic heuristic = EuclideanHeuristic.admissibleFor(graph);

        assertEquals(0.0, heuristic.getScale());
        PathResult result = new AStarAlgorithm("A", "B", heuristic).execute(graph);
        assertEquals(2.0, result.getTotalCost(), 0.001);
    }

    @Test
    void testBfs() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));
        graph.addNode(new Node("D"));

        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("A", "C", 1.0);
        graph.addUndirectedEdge("B", "D", 1.0);

        BfsAlgorithm bfs = new BfsAlgorithm("A");
        List<String> result = bfs.execute(graph);

        assertEquals("A", result.get(0));
        assertEquals(4, result.size());
        // B and C should come before D
        assertTrue(result.indexOf("B") < result.indexOf("D"));
        assertTrue(result.indexOf("C") < result.indexOf("D"));
    }

    @Test
    void testDfs() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));

        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);

        DfsAlgorithm dfs = new DfsAlgorithm("A");
        List<String> result = dfs.execute(graph);

        assertEquals("A", result.get(0));
        assertEquals(3, result.size());
        assertTrue(result.contains("B"));
        assertTrue(result.contains("C"));
    }

    @Test
    void testDfsGoesDeepBeforeWide() {
        // A -> B -> D, A -> C: recursive DFS order is A, B, D, C
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        for (String id : List.of("A", "B", "C", "D")) {
            graph.addNode(new Node(id));
        }
        graph.addEdge("A", "B", 1.0);
        graph.addEdge("A", "C", 1.0);
        graph.addEdge("B", "D", 1.0);

        assertEquals(List.of("A", "B", "D", "C"), new DfsAlgorithm("A").execute(graph));
    }

    @Test
    void testDfsHandlesVeryLongChainWithoutStackOverflow() {
        int n = 200_000;
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        for (int i = 0; i < n; i++) {
            graph.addNode(new Node("N" + i));
        }
        for (int i = 0; i < n - 1; i++) {
            graph.addEdge("N" + i, "N" + (i + 1), 1.0);
        }

        List<String> result = new DfsAlgorithm("N0").execute(graph);

        assertEquals(n, result.size());
        assertEquals("N" + (n - 1), result.get(n - 1));
    }

    @Test
    void testLouvain() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));
        graph.addNode(new Node("D"));

        // Clique 1
        graph.addUndirectedEdge("A", "B", 1.0);

        // Clique 2
        graph.addUndirectedEdge("C", "D", 1.0);

        // Weak bridge
        graph.addUndirectedEdge("B", "C", 0.1);

        LouvainAlgorithm louvain = new LouvainAlgorithm(1.0, 10);
        Map<String, String> communities = louvain.execute(graph);

        assertEquals(communities.get("A"), communities.get("B"));
        assertEquals(communities.get("C"), communities.get("D"));
        assertNotEquals(communities.get("A"), communities.get("C"));
    }

    @Test
    void testClosenessCentrality() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));

        // A--B--C (linear chain)
        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);

        ClosenessCentralityAlgorithm algo = new ClosenessCentralityAlgorithm();
        Map<String, Double> result = algo.execute(graph);

        // B is the most central node (distance 1 to both A and C)
        assertTrue(result.get("B") > result.get("A"));
        assertTrue(result.get("B") > result.get("C"));
    }

    @Test
    void testClosenessConnectedGraphKeepsClassicFormula() {
        // A--B--C with weights 1 and 2: B sums 1 + 2 = 3, so (3 - 1) / 3
        Map<String, Double> result = new ClosenessCentralityAlgorithm().execute(graphOf(false,
                new String[][]{{"A", "B", "1"}, {"B", "C", "2"}}));

        assertEquals(2.0 / 3.0, result.get("B"), 1e-9);
        assertEquals(2.0 / 4.0, result.get("A"), 1e-9); // 1 + 3
        assertEquals(2.0 / 5.0, result.get("C"), 1e-9); // 2 + 3
    }

    @Test
    void testClosenessIsNotZeroWhenGraphIsDisconnected() {
        // Two components, A--B--C and D--E, plus isolated F (n = 6)
        AdjacencyListGraph graph = graphOf(false, new String[][]{
                {"A", "B", "1"}, {"B", "C", "1"}, {"D", "E", "1"}});
        graph.addNode(new Node("F"));

        Map<String, Double> result = new ClosenessCentralityAlgorithm().execute(graph);

        // B reaches 2 of 5 others at total distance 2: (2/5) * (2/2)
        assertEquals(0.4, result.get("B"), 1e-9);
        // A reaches 2 at total distance 3: (2/5) * (2/3)
        assertEquals(4.0 / 15.0, result.get("A"), 1e-9);
        // D reaches 1 at distance 1: (1/5) * 1
        assertEquals(0.2, result.get("D"), 1e-9);
        assertEquals(0.0, result.get("F"), 1e-9);
        assertTrue(result.get("B") > result.get("A"));
        assertTrue(result.get("A") > result.get("D"));
    }

    @Test
    void testClosenessDirectedFollowsOutgoingEdges() {
        // A -> B -> C: C reaches nothing, A reaches everything
        AdjacencyListGraph graph = graphOf(true, new String[][]{{"A", "B", "1"}, {"B", "C", "1"}});

        Map<String, Double> result = new ClosenessCentralityAlgorithm().execute(graph);

        assertEquals(2.0 / 3.0, result.get("A"), 1e-9); // (2/2) * (2/3)
        assertEquals(0.5, result.get("B"), 1e-9);       // (1/2) * (1/1)
        assertEquals(0.0, result.get("C"), 1e-9);
    }

    private static AdjacencyListGraph graphOf(boolean directed, String[][] edges) {
        AdjacencyListGraph graph = new AdjacencyListGraph(directed);
        for (String[] e : edges) {
            graph.addNode(new Node(e[0]));
            graph.addNode(new Node(e[1]));
            double w = Double.parseDouble(e[2]);
            if (directed) {
                graph.addEdge(e[0], e[1], w);
            } else {
                graph.addUndirectedEdge(e[0], e[1], w);
            }
        }
        return graph;
    }

    @Test
    void testBetweennessCentralityUnweighted() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));

        // A--B--C (linear chain)
        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);

        BetweennessCentralityAlgorithm algo = new BetweennessCentralityAlgorithm(false);
        Map<String, Double> result = algo.execute(graph);

        // B should have the highest betweenness (all A-C paths go through B)
        assertTrue(result.get("B") > result.get("A"));
        assertTrue(result.get("B") > result.get("C"));
        assertEquals(0.0, result.get("A"), 0.001);
        assertEquals(0.0, result.get("C"), 0.001);
    }

    @Test
    void testBetweennessCentralityWeighted() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));

        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);
        graph.addUndirectedEdge("A", "C", 5.0);

        BetweennessCentralityAlgorithm algo = new BetweennessCentralityAlgorithm(true);
        Map<String, Double> result = algo.execute(graph);

        // B is on the shortest A-C path (cost 2 vs direct 5)
        assertTrue(result.get("B") > 0.0);
    }

    @Test
    void testGraphRemoveNode() {
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addNode(new Node("C"));
        graph.addUndirectedEdge("A", "B", 1.0);
        graph.addUndirectedEdge("B", "C", 1.0);

        assertTrue(graph.removeNode("B"));
        assertEquals(2, graph.getNodeCount());
        assertTrue(graph.getEdges("A").isEmpty());
        assertTrue(graph.getEdges("C").isEmpty());
        assertFalse(graph.removeNode("B")); // Already removed
    }

    @Test
    void testGraphRemoveEdge() {
        AdjacencyListGraph graph = new AdjacencyListGraph(true);
        graph.addNode(new Node("A"));
        graph.addNode(new Node("B"));
        graph.addEdge("A", "B", 1.0);

        assertTrue(graph.removeEdge("A", "B"));
        assertTrue(graph.getEdges("A").isEmpty());
        assertFalse(graph.removeEdge("A", "B")); // Already removed
    }

    @Test
    void testWeightedBetweennessWithZeroWeightEdges() {
        // A -0- B -1- C: the only path between A and C goes through B, whatever the weights.
        AdjacencyListGraph graph = new AdjacencyListGraph(false);
        for (String id : List.of("A", "B", "C")) graph.addNode(new Node(id));
        graph.addUndirectedEdge("A", "B", 0.0);
        graph.addUndirectedEdge("B", "C", 1.0);
        graph.addUndirectedEdge("B", "B", 0.0); // a free self-loop changes nothing either

        Map<String, Double> result = new BetweennessCentralityAlgorithm(true).execute(graph);
        assertEquals(0.0, result.get("A"), 1e-9);
        assertEquals(1.0, result.get("B"), 1e-9);
        assertEquals(0.0, result.get("C"), 1e-9);
    }
}
