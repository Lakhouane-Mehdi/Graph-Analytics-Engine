package com.graphanalytics.service;

import com.graphanalytics.algorithm.*;
import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Node;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

@Service
public class GraphService {

    /** A stored graph plus the last time anyone used it, for idle expiry and LRU eviction. */
    private static final class Entry {
        final AdjacencyListGraph graph;
        volatile long lastAccess;

        Entry(AdjacencyListGraph graph, long now) {
            this.graph = graph;
            this.lastAccess = now;
        }
    }

    private final Map<String, Entry> graphs = new ConcurrentHashMap<>();
    private final int maxGraphs;
    private final long idleTtlMillis;
    private final LongSupplier clock;
    /** Time limit and concurrency cap for PageRank, Louvain, closeness and betweenness. */
    private final AlgorithmGate gate;
    /** Most nodes and edges one graph may hold, however many requests build it. */
    private final int maxNodes;
    private final long maxEdges;

    @Autowired
    public GraphService(@Value("${app.graphs.max-count:100}") int maxGraphs,
                        @Value("${app.graphs.idle-ttl-minutes:60}") long idleTtlMinutes,
                        @Value("${app.algorithms.time-limit:30s}") Duration timeLimit,
                        @Value("${app.algorithms.max-concurrent:2}") int maxConcurrent,
                        @Value("${app.algorithms.queue-wait:5s}") Duration queueWait,
                        @Value("${app.graphs.max-nodes:100000}") int maxNodes,
                        @Value("${app.graphs.max-edges:500000}") long maxEdges) {
        this(maxGraphs, Duration.ofMinutes(idleTtlMinutes).toMillis(), System::currentTimeMillis,
                new AlgorithmGate(timeLimit, maxConcurrent, queueWait), maxNodes, maxEdges);
    }

    GraphService(int maxGraphs, long idleTtlMillis, LongSupplier clock) {
        this(maxGraphs, idleTtlMillis, clock, AlgorithmGate.UNLIMITED, Integer.MAX_VALUE, Long.MAX_VALUE);
    }

    GraphService(int maxGraphs, long idleTtlMillis, LongSupplier clock, AlgorithmGate gate,
                 int maxNodes, long maxEdges) {
        if (maxGraphs < 1) {
            throw new IllegalArgumentException("app.graphs.max-count must be at least 1.");
        }
        this.maxGraphs = maxGraphs;
        this.idleTtlMillis = idleTtlMillis;
        this.clock = clock;
        this.gate = gate;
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

    public String createGraph(boolean isDirected) {
        String id = UUID.randomUUID().toString();
        graphs.put(id, new Entry(new AdjacencyListGraph(isDirected), clock.getAsLong()));
        evict(id);
        return id;
    }

    /** Removes a graph. Returns false if it did not exist. */
    public boolean deleteGraph(String id) {
        return graphs.remove(id) != null;
    }

    public int graphCount() {
        return graphs.size();
    }

    /**
     * Drops graphs idle longer than the TTL, then the least recently used ones
     * until at most maxGraphs remain. The graph just created is never dropped.
     */
    private synchronized void evict(String keepId) {
        long now = clock.getAsLong();
        if (idleTtlMillis > 0) {
            graphs.entrySet().removeIf(e ->
                    !e.getKey().equals(keepId) && now - e.getValue().lastAccess > idleTtlMillis);
        }
        while (graphs.size() > maxGraphs) {
            String oldest = null;
            long oldestAccess = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> e : graphs.entrySet()) {
                if (!e.getKey().equals(keepId) && e.getValue().lastAccess < oldestAccess) {
                    oldest = e.getKey();
                    oldestAccess = e.getValue().lastAccess;
                }
            }
            if (oldest == null) {
                break;
            }
            graphs.remove(oldest);
        }
    }

    public String seedRandomGraph(boolean isDirected, int numNodes, int numEdges) {
        checkSize(numNodes, numEdges);
        if (numNodes < 2 && numEdges > 0) {
            throw new IllegalArgumentException("Random edges need at least 2 nodes.");
        }
        String id = createGraph(isDirected);
        AdjacencyListGraph graph = getGraphOrThrow(id);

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
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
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
        AdjacencyListGraph graph = getGraphOrThrow(graphId);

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

    public AdjacencyListGraph getGraph(String id) {
        Entry entry = graphs.get(id);
        if (entry == null) {
            return null;
        }
        entry.lastAccess = clock.getAsLong();
        return entry.graph;
    }

    public boolean isDirected(String id) {
        return getGraphOrThrow(id).isDirected();
    }

    private AdjacencyListGraph getGraphOrThrow(String id) {
        AdjacencyListGraph graph = getGraph(id);
        if (graph == null) {
            throw new IllegalArgumentException("Graph not found: " + id);
        }
        return graph;
    }

    public Map<String, Double> runPageRank(String graphId, Double dampingFactor, Integer maxIterations) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        double damping = dampingFactor != null ? dampingFactor : 0.85;
        int iterations = maxIterations != null ? maxIterations : 100;
        return gate.run(deadline -> new PageRankAlgorithm(damping, iterations, 1e-6, deadline).execute(graph));
    }

    public PathResult runDijkstra(String graphId, String sourceId, String targetId) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        GraphValidator.validateNoNegativeWeights(graph);
        DijkstraAlgorithm algo = new DijkstraAlgorithm(sourceId, targetId);
        return algo.execute(graph);
    }

    public PathResult runAStar(String graphId, String sourceId, String targetId) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        GraphValidator.validateNoNegativeWeights(graph);
        AStarAlgorithm algo = new AStarAlgorithm(sourceId, targetId, EuclideanHeuristic.admissibleFor(graph));
        return algo.execute(graph);
    }

    public Map<String, String> runLouvain(String graphId) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        GraphValidator.validateNoNegativeWeights(graph); // modularity needs non-negative weights
        return gate.run(deadline -> new LouvainAlgorithm(1.0, 100, deadline).execute(graph));
    }

    public java.util.List<String> runBfs(String graphId, String sourceId) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        BfsAlgorithm algo = new BfsAlgorithm(sourceId);
        return algo.execute(graph);
    }

    public java.util.List<String> runDfs(String graphId, String sourceId) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        DfsAlgorithm algo = new DfsAlgorithm(sourceId);
        return algo.execute(graph);
    }

    public Map<String, Double> runClosenessCentrality(String graphId) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        GraphValidator.validateNoNegativeWeights(graph); // distances come from Dijkstra
        return gate.run(deadline -> new ClosenessCentralityAlgorithm(deadline).execute(graph));
    }

    public Map<String, Double> runBetweennessCentrality(String graphId, boolean isWeighted) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        GraphValidator.validateNotEmpty(graph);
        if (isWeighted) {
            GraphValidator.validateNoNegativeWeights(graph);
        }
        return gate.run(deadline -> new BetweennessCentralityAlgorithm(isWeighted, deadline).execute(graph));
    }

    public List<Node> getNodesPaginated(String graphId, int page, int size) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
        return graph.getNodes().stream()
                .skip((long) page * size)
                .limit(size)
                .toList();
    }

    /** One page of edges; an undirected edge is listed once (see AdjacencyListGraph#forEachEdge). */
    public List<com.graphanalytics.domain.Edge> getEdgesPaginated(String graphId, int page, int size) {
        AdjacencyListGraph graph = getGraphOrThrow(graphId);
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

    public static class NodeDto {
        private String id;
        private Map<String, Object> properties;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public Map<String, Object> getProperties() {
            return properties;
        }

        public void setProperties(Map<String, Object> properties) {
            this.properties = properties;
        }
    }

    public static class EdgeDto {
        private String source;
        private String target;
        private double weight = 1.0;

        public String getSource() {
            return source;
        }

        public void setSource(String source) {
            this.source = source;
        }

        public String getTarget() {
            return target;
        }

        public void setTarget(String target) {
            this.target = target;
        }

        public double getWeight() {
            return weight;
        }

        public void setWeight(double weight) {
            this.weight = weight;
        }
    }
}
