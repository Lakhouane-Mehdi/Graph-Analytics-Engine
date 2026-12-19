package com.graphanalytics.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AdjacencyListGraphTest {

    private static AdjacencyListGraph graph(boolean directed, String... ids) {
        AdjacencyListGraph g = new AdjacencyListGraph(directed);
        for (String id : ids) g.addNode(new Node(id));
        return g;
    }

    private static List<String> targets(AdjacencyListGraph g, String id) {
        return g.getEdges(id).stream().map(e -> e.getTarget().getId()).toList();
    }

    private static List<String> sources(AdjacencyListGraph g, String id) {
        return g.getIncomingEdges(id).stream().map(e -> e.getSource().getId()).toList();
    }

    @Test
    void keepsNodeAndEdgeInsertionOrder() {
        AdjacencyListGraph g = graph(true, "C", "A", "B");
        g.addEdge("A", "C", 1);
        g.addEdge("A", "B", 2);
        g.addNode(new Node("A")); // duplicate: ignored

        List<String> ids = new ArrayList<>();
        for (Node node : g.getNodes()) ids.add(node.getId());
        assertEquals(List.of("C", "A", "B"), ids);
        assertEquals(List.of("C", "B"), targets(g, "A"));
        assertEquals(List.of("A"), sources(g, "B"));
        assertEquals(2, g.getEdgeCount());
    }

    @Test
    void undirectedEdgesShowUpBothWays() {
        AdjacencyListGraph g = graph(false, "A", "B");
        g.addUndirectedEdge("A", "B", 3);

        assertEquals(List.of("B"), targets(g, "A"));
        assertEquals(List.of("A"), targets(g, "B"));
        assertEquals(List.of("B"), sources(g, "A"));
        assertEquals(3.0, g.getIncomingEdges("A").get(0).getWeight());
        assertEquals(2, g.getEdgeCount());
    }

    @Test
    void removeNodeDropsEveryEdgeTouchingIt() {
        for (boolean directed : new boolean[]{true, false}) {
            AdjacencyListGraph g = graph(directed, "A", "B", "C");
            g.addUndirectedEdge("A", "B", 1);
            g.addUndirectedEdge("B", "C", 1);
            g.addUndirectedEdge("B", "B", 1); // self-loop

            assertTrue(g.removeNode("B"));
            assertFalse(g.removeNode("B"));

            assertTrue(g.getNode("B").isEmpty());
            assertEquals(2, g.getNodeCount());
            assertTrue(targets(g, "A").isEmpty());
            assertTrue(sources(g, "C").isEmpty());
            assertEquals(0, g.getEdgeCount());
            assertThrows(IllegalArgumentException.class, () -> g.addEdge("A", "B", 1));
        }
    }

    @Test
    void removeEdgeOnAnUndirectedGraphRemovesBothDirections() {
        AdjacencyListGraph g = graph(false, "A", "B", "C");
        g.addUndirectedEdge("A", "B", 1);
        g.addUndirectedEdge("A", "C", 1);

        assertTrue(g.removeEdge("B", "A"));
        assertEquals(List.of("C"), targets(g, "A"));
        assertTrue(targets(g, "B").isEmpty());
        assertFalse(g.removeEdge("A", "B"));
    }

    @Test
    void addEdgeOnAnUndirectedGraphAddsBothDirections() {
        AdjacencyListGraph g = graph(false, "A", "B");
        g.addEdge("A", "B", 1);
        assertEquals(List.of("A"), targets(g, "B"));
    }

    @Test
    void snapshotRenumbersLiveNodesDensely() {
        AdjacencyListGraph g = graph(true, "A", "B", "C", "D");
        g.addEdge("A", "D", 4);
        g.addEdge("D", "C", 2);
        g.addEdge("C", "A", 1);
        g.removeNode("B");

        GraphSnapshot s = g.snapshot();

        assertEquals(3, s.n);
        assertArrayEquals(new String[]{"A", "C", "D"}, s.ids);
        int a = s.indexOf("A"), c = s.indexOf("C"), d = s.indexOf("D");
        assertEquals(-1, s.indexOf("B"));
        assertEquals(1, s.outDegree(a));
        assertEquals(d, s.outTarget[s.outStart[a]]);
        assertEquals(4.0, s.outWeight[s.outStart[a]]);
        // incoming: C <- D
        assertEquals(1, s.inStart[c + 1] - s.inStart[c]);
        assertEquals(d, s.inSource[s.inStart[c]]);
        assertEquals(3, s.entryCount());
    }

    @Test
    void snapshotIsNotAffectedByLaterChanges() {
        AdjacencyListGraph g = graph(true, "A", "B");
        g.addEdge("A", "B", 1);
        GraphSnapshot s = g.snapshot();

        g.addNode(new Node("C"));
        g.addEdge("A", "C", 1);
        g.removeEdge("A", "B");

        assertEquals(2, s.n);
        assertEquals(1, s.entryCount());
        assertEquals(s.indexOf("B"), s.outTarget[0]);
    }

    @Test
    void edgeListsGrowPastTheirFirstCapacity() {
        AdjacencyListGraph g = new AdjacencyListGraph(true);
        for (int i = 0; i < 100; i++) g.addNode(new Node("N" + i));
        for (int i = 1; i < 100; i++) g.addEdge("N0", "N" + i, i);

        assertEquals(99, g.getEdges("N0").size());
        assertEquals(99.0, g.getEdges("N0").get(98).getWeight());
        assertEquals(99, g.snapshot().outDegree(0));
    }
}
