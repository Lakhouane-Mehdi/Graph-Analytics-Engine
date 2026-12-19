package com.graphanalytics.service;

import com.graphanalytics.api.EdgeDto;
import com.graphanalytics.api.NodeDto;
import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Node;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

/** Builds and edits graphs: seeding, nodes, edges, paging and the per-graph size limits. */
@Service
public class GraphService {

    private final GraphRegistry registry;
    /** Most nodes and edges one graph may hold, however many requests build it. */
    private final int maxNodes;
    private final long maxEdges;

    @Autowired
    public GraphService(GraphRegistry registry,
                        @Value("${app.graphs.max-nodes:100000}") int maxNodes,
                        @Value("${app.graphs.max-edges:500000}") long maxEdges) {
        this.registry = registry;
        this.maxNodes = maxNodes;
        this.maxEdges = maxEdges;
    }

    /** Edges as the API lists them: an undirected edge (stored both ways) counts once. */
    private static long edgeCount(AdjacencyListGraph graph) {
        long entries = graph.getEdgeCount();
        return graph.isDirected() ? entries : entries / 2;
    }

    /**
     * Rejects a graph of this size. Checked before a request changes anything, so a refused
     * request adds nothing. (Two concurrent requests to one graph can each pass the check and
     * overshoot by at most one request's worth, which the per-request caps bound.)
     */
    public void checkSize(long nodes, long edges) {
        if (nodes > maxNodes) {
            throw new IllegalArgumentException("A graph can have at most " + maxNodes
                    + " nodes (app.graphs.max-nodes); this would make " + nodes + ".");
        }
        if (edges > maxEdges) {
            throw new IllegalArgumentException("A graph can have at most " + maxEdges
                    + " edges (app.graphs.max-edges); this would make " + edges + ".");
        }
    }

    /** How many of these ids the graph doesn't have yet. */
    private static long newIds(AdjacencyListGraph graph, java.util.Collection<String> ids) {
        return ids.stream().distinct().filter(id -> graph.getNode(id).isEmpty()).count();
    }





    public String seedRandomGraph(boolean isDirected, int numNodes, int numEdges) {
        checkSize(numNodes, numEdges);
        if (numNodes < 2 && numEdges > 0) {
            throw new IllegalArgumentException("Random edges need at least 2 nodes.");
        }
        String id = registry.createGraph(isDirected);
        AdjacencyListGraph graph = registry.getOrThrow(id);

        List<String> nodeIds = new java.util.ArrayList<>();
        for (int i = 0; i < numNodes; i++) {
            String nodeId = "N" + i;
            graph.addNode(new Node(nodeId));
            nodeIds.add(nodeId);
        }

        java.util.Random rand = new java.util.Random();
        for (int i = 0; i < numEdges; i++) {
            // Pick the target among the other nodes, so there are no self-loops and every
            // edge asked for is made (dropping self-loops used to lose about 1 in numNodes).
            int s = rand.nextInt(numNodes);
            int t = rand.nextInt(numNodes - 1);
            if (t >= s) t++;
            double weight = Math.round(rand.nextDouble() * 10.0 * 100.0) / 100.0;
            if (isDirected) {
                graph.addEdge(nodeIds.get(s), nodeIds.get(t), weight);
            } else {
                graph.addUndirectedEdge(nodeIds.get(s), nodeIds.get(t), weight);
            }
        }
        return id;
    }

    /** Checks a whole batch of edges, so a bad one is rejected before any is added. */
    public static void validateEdges(List<EdgeDto> edges) {
        for (EdgeDto edge : edges) {
            if (edge == null || edge.getSource() == null || edge.getSource().isBlank()
                    || edge.getTarget() == null || edge.getTarget().isBlank()) {
                throw new IllegalArgumentException("Every edge needs a non-empty source and target.");
            }
            if (!Double.isFinite(edge.getWeight())) {
                throw new IllegalArgumentException("Edge weights must be finite numbers.");
            }
        }
    }

    public void addEdges(String graphId, List<EdgeDto> edges) {
        AdjacencyListGraph graph = registry.getOrThrow(graphId);
        validateEdges(edges);
        List<String> endpoints = new java.util.ArrayList<>(edges.size() * 2);
        for (EdgeDto edge : edges) {
            endpoints.add(edge.getSource());
            endpoints.add(edge.getTarget());
        }
        checkSize(graph.getNodeCount() + newIds(graph, endpoints), edgeCount(graph) + edges.size());

        for (EdgeDto edge : edges) {
            // Ensure nodes exist before adding edges
            if (graph.getNode(edge.getSource()).isEmpty()) {
                graph.addNode(new Node(edge.getSource()));
            }
            if (graph.getNode(edge.getTarget()).isEmpty()) {
                graph.addNode(new Node(edge.getTarget()));
            }

            if (graph.isDirected()) {
                graph.addEdge(edge.getSource(), edge.getTarget(), edge.getWeight());
            } else {
                graph.addUndirectedEdge(edge.getSource(), edge.getTarget(), edge.getWeight());
            }
        }
    }

    /**
     * Adds nodes that don't exist yet and merges the given properties (e.g. "x"/"y") into each node.
     * Validates the whole batch before changing anything.
     */
    public void upsertNodes(String graphId, List<NodeDto> nodes) {
        AdjacencyListGraph graph = registry.getOrThrow(graphId);

        for (NodeDto dto : nodes) {
            if (dto == null || dto.getId() == null || dto.getId().isBlank()) {
                throw new IllegalArgumentException("Every node needs a non-empty id.");
            }
        }

        checkSize(graph.getNodeCount() + newIds(graph, nodes.stream().map(dto -> dto.getId()).toList()),
                edgeCount(graph));

        for (NodeDto dto : nodes) {
            graph.addNode(new Node(dto.getId())); // no-op if it already exists
            Node node = graph.getNode(dto.getId())
                    .orElseThrow(() -> new IllegalStateException("Node vanished: " + dto.getId()));
            node.mergeProperties(dto.getProperties());
        }
    }




    public List<Node> getNodesPaginated(String graphId, int page, int size) {
        AdjacencyListGraph graph = registry.getOrThrow(graphId);
        return graph.getNodes().stream()
                .skip((long) page * size)
                .limit(size)
                .toList();
    }

    /** One page of edges; an undirected edge is listed once (see AdjacencyListGraph#forEachEdge). */
    public List<com.graphanalytics.domain.Edge> getEdgesPaginated(String graphId, int page, int size) {
        AdjacencyListGraph graph = registry.getOrThrow(graphId);
        long skip = (long) page * size;
        List<com.graphanalytics.domain.Edge> result = new java.util.ArrayList<>(size);
        long[] seen = {0};
        // Walks the edges in place and builds objects only for this page.
        graph.forEachEdge((source, target, weight) -> {
            if (seen[0]++ >= skip) {
                result.add(new com.graphanalytics.domain.Edge(source, target, weight));
            }
            return result.size() < size;
        });
        return result;
    }
}
