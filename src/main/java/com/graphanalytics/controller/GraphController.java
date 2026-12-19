package com.graphanalytics.controller;

import com.graphanalytics.api.AlgorithmResultWrapper;
import com.graphanalytics.api.EdgeDto;
import com.graphanalytics.api.GraphCreatedResponse;
import com.graphanalytics.api.NodeDto;
import com.graphanalytics.algorithm.PathResult;
import com.graphanalytics.domain.Edge;
import com.graphanalytics.domain.Node;
import com.graphanalytics.service.AlgorithmService;
import com.graphanalytics.service.GraphRegistry;
import com.graphanalytics.service.GraphService;
import com.graphanalytics.service.GraphStorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/graphs")
public class GraphController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(GraphController.class);

    private final GraphRegistry registry;
    private final GraphService graphService;
    private final AlgorithmService algorithmService;
    private final GraphStorageService graphStorageService;

    public GraphController(GraphRegistry registry, GraphService graphService, AlgorithmService algorithmService,
                           GraphStorageService graphStorageService) {
        this.registry = registry;
        this.algorithmService = algorithmService;
        this.graphService = graphService;
        this.graphStorageService = graphStorageService;
    }

    @Operation(summary = "Create an empty graph")
    @ApiResponse(responseCode = "200", description = "Graph created successfully")
    @Tag(name = "Graph Management")
    @PostMapping
    public ResponseEntity<GraphCreatedResponse> createGraph(@RequestParam(defaultValue = "false") boolean directed) {
        String id = registry.createGraph(directed);
        return ResponseEntity.ok(new GraphCreatedResponse(id, directed));
    }

    @Operation(summary = "Delete a graph and free its memory")
    @ApiResponse(responseCode = "204", description = "Graph deleted")
    @ApiResponse(responseCode = "404", description = "No graph with that id")
    @Tag(name = "Graph Management")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteGraph(@PathVariable String id) {
        return registry.deleteGraph(id)
                ? ResponseEntity.noContent().build()
                : ResponseEntity.notFound().build();
    }

    @Operation(summary = "Create and seed a graph with random nodes and edges")
    @ApiResponse(responseCode = "200", description = "Random graph created successfully")
    @Tag(name = "Graph Management")
    @PostMapping("/seed/random")
    public ResponseEntity<GraphCreatedResponse> seedRandomGraph(
            @RequestParam(defaultValue = "false") boolean directed,
            @Parameter(description = "Number of nodes (1-10000)") @RequestParam(defaultValue = "100") int nodes,
            @Parameter(description = "Number of edges (0-100000)") @RequestParam(defaultValue = "300") int edges) {
        if (nodes < 1 || nodes > 10000) {
            throw new IllegalArgumentException("Node count must be between 1 and 10000.");
        }
        if (edges < 0 || edges > 100000) {
            throw new IllegalArgumentException("Edge count must be between 0 and 100000.");
        }
        String id = graphService.seedRandomGraph(directed, nodes, edges);
        return ResponseEntity.ok(new GraphCreatedResponse(id, directed));
    }

    @Operation(summary = "Add edges to an existing graph")
    @ApiResponse(responseCode = "200", description = "Edges added successfully")
    @Tag(name = "Graph Management")
    @PostMapping("/{id}/edges")
    public ResponseEntity<Void> addEdges(@PathVariable String id, @RequestBody List<EdgeDto> edges) {
        if (edges.size() > 100000) {
            throw new IllegalArgumentException("At most 100000 edges per request.");
        }
        graphService.addEdges(id, edges);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "Add nodes or update their properties",
            description = "Creates nodes that don't exist (including isolated ones) and merges the given properties, "
                    + "such as the x/y coordinates A* uses for its estimate.")
    @ApiResponse(responseCode = "200", description = "Nodes added or updated")
    @Tag(name = "Graph Management")
    @PostMapping("/{id}/nodes")
    public ResponseEntity<Void> upsertNodes(@PathVariable String id, @RequestBody List<NodeDto> nodes) {
        if (nodes.size() > 10000) {
            throw new IllegalArgumentException("At most 10000 nodes per request.");
        }
        graphService.upsertNodes(id, nodes);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "Get paginated nodes of a graph")
    @Tag(name = "Graph Management")
    @GetMapping("/{id}/nodes")
    public ResponseEntity<List<Node>> getNodes(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        if (page < 0) throw new IllegalArgumentException("Page must be >= 0.");
        if (size < 1 || size > 1000) throw new IllegalArgumentException("Size must be between 1 and 1000.");
        return ResponseEntity.ok(graphService.getNodesPaginated(id, page, size));
    }

    @Operation(summary = "Get paginated edges of a graph")
    @Tag(name = "Graph Management")
    @GetMapping("/{id}/edges")
    public ResponseEntity<List<Edge>> getEdges(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        if (page < 0) throw new IllegalArgumentException("Page must be >= 0.");
        if (size < 1 || size > 1000) throw new IllegalArgumentException("Size must be between 1 and 1000.");
        return ResponseEntity.ok(graphService.getEdgesPaginated(id, page, size));
    }

    @Operation(summary = "Run PageRank algorithm on a graph")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/pagerank")
    public ResponseEntity<AlgorithmResultWrapper<Map<String, Double>>> runPageRank(
            @PathVariable String id,
            @Parameter(description = "Damping factor (0.0-1.0)") @RequestParam(required = false) Double dampingFactor,
            @Parameter(description = "Max iterations (1-10000)") @RequestParam(required = false) Integer maxIterations) {
        // Written as "not inside" so NaN, which fails every comparison, is refused too.
        if (dampingFactor != null && !(dampingFactor >= 0.0 && dampingFactor <= 1.0)) {
            throw new IllegalArgumentException("Damping factor must be between 0.0 and 1.0.");
        }
        if (maxIterations != null && (maxIterations < 1 || maxIterations > 10000)) {
            throw new IllegalArgumentException("Max iterations must be between 1 and 10000.");
        }
        long start = System.currentTimeMillis();
        Map<String, Double> result = algorithmService.runPageRank(id, dampingFactor, maxIterations);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Find shortest path using Dijkstra's algorithm")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/shortest-path/dijkstra")
    public ResponseEntity<AlgorithmResultWrapper<PathResult>> runDijkstra(
            @PathVariable String id,
            @RequestParam String source,
            @RequestParam String target) {
        long start = System.currentTimeMillis();
        PathResult result = algorithmService.runDijkstra(id, source, target);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Find shortest path using A* algorithm")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/shortest-path/astar")
    public ResponseEntity<AlgorithmResultWrapper<PathResult>> runAStar(
            @PathVariable String id,
            @RequestParam String source,
            @RequestParam String target) {
        long start = System.currentTimeMillis();
        PathResult result = algorithmService.runAStar(id, source, target);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Detect communities using Louvain algorithm")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/community/louvain")
    public ResponseEntity<AlgorithmResultWrapper<Map<String, String>>> runLouvain(@PathVariable String id) {
        long start = System.currentTimeMillis();
        Map<String, String> result = algorithmService.runLouvain(id);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Run breadth-first search traversal")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/traversal/bfs")
    public ResponseEntity<AlgorithmResultWrapper<List<String>>> runBfs(
            @PathVariable String id, @RequestParam String source) {
        long start = System.currentTimeMillis();
        List<String> result = algorithmService.runBfs(id, source);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Run depth-first search traversal")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/traversal/dfs")
    public ResponseEntity<AlgorithmResultWrapper<List<String>>> runDfs(
            @PathVariable String id, @RequestParam String source) {
        long start = System.currentTimeMillis();
        List<String> result = algorithmService.runDfs(id, source);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Compute closeness centrality for all nodes")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/centrality/closeness")
    public ResponseEntity<AlgorithmResultWrapper<Map<String, Double>>> runClosenessCentrality(@PathVariable String id) {
        long start = System.currentTimeMillis();
        Map<String, Double> result = algorithmService.runClosenessCentrality(id);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Compute betweenness centrality for all nodes")
    @Tag(name = "Algorithms")
    @PostMapping("/{id}/algorithms/centrality/betweenness")
    public ResponseEntity<AlgorithmResultWrapper<Map<String, Double>>> runBetweennessCentrality(
            @PathVariable String id,
            @RequestParam(defaultValue = "false") boolean weighted) {
        long start = System.currentTimeMillis();
        Map<String, Double> result = algorithmService.runBetweennessCentrality(id, weighted);
        return ResponseEntity.ok(new AlgorithmResultWrapper<>(result, System.currentTimeMillis() - start));
    }

    @Operation(summary = "Save a graph to a file")
    @ApiResponse(responseCode = "200", description = "Graph saved successfully")
    @ApiResponse(responseCode = "500", description = "I/O error during save")
    @Tag(name = "Persistence")
    @PostMapping("/{id}/save")
    public ResponseEntity<String> saveGraph(@PathVariable String id, @RequestParam String filename) {
        try {
            graphStorageService.saveGraphToFile(id, filename);
            return ResponseEntity.ok().build();
        } catch (IOException e) {
            log.error("Saving graph {} to {} failed", id, filename, e);
            return ResponseEntity.internalServerError().body("Could not write the file on the server.");
        }
    }

    @Operation(summary = "Load a graph from a file")
    @ApiResponse(responseCode = "200", description = "Graph loaded successfully")
    @ApiResponse(responseCode = "500", description = "I/O error during load")
    @Tag(name = "Persistence")
    @PostMapping("/load")
    public ResponseEntity<?> loadGraph(@RequestParam String filename) {
        try {
            String newId = graphStorageService.loadGraphFromFile(filename);
            return ResponseEntity.ok(new GraphCreatedResponse(newId, registry.isDirected(newId)));
        } catch (IOException e) {
            log.error("Loading graph from {} failed", filename, e);
            return ResponseEntity.internalServerError().body("Could not read the file on the server.");
        }
    }
}
