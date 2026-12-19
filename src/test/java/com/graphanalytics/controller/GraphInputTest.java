package com.graphanalytics.controller;

import tools.jackson.databind.ObjectMapper;
import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.service.GraphService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Edge input validation and save/load round trips. */
@SuppressWarnings("null")
@SpringBootTest
@AutoConfigureMockMvc
class GraphInputTest {

    private static final String FILE = "roundtrip-test.json";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private GraphService graphService;

    @AfterEach
    void deleteFile() throws Exception {
        Files.deleteIfExists(Path.of("graph-data", FILE));
    }

    private String createGraph(boolean directed) throws Exception {
        String body = mockMvc.perform(post("/api/graphs").param("directed", String.valueOf(directed)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asString();
    }

    private void addEdges(String graphId, String json) throws Exception {
        mockMvc.perform(post("/api/graphs/{id}/edges", graphId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk());
    }

    private String saveAndLoad(String graphId) throws Exception {
        mockMvc.perform(post("/api/graphs/{id}/save", graphId).param("filename", FILE))
                .andExpect(status().isOk());
        String body = mockMvc.perform(post("/api/graphs/load").param("filename", FILE))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asString();
    }

    private AdjacencyListGraph graph(String id) {
        AdjacencyListGraph graph = graphService.getGraph(id);
        assertNotNull(graph);
        return graph;
    }

    @Test
    void undirectedRoundTripKeepsEveryEdgeOnce() throws Exception {
        String id = createGraph(false);
        addEdges(id, """
                [{"source":"A","target":"B","weight":1},
                 {"source":"A","target":"B","weight":2},
                 {"source":"B","target":"C","weight":3},
                 {"source":"C","target":"C","weight":4}]""");
        long before = graph(id).getEdgeCount();

        String loaded = saveAndLoad(id);
        assertEquals(before, graph(loaded).getEdgeCount());

        // A second round trip must not grow it either.
        assertEquals(before, graph(saveAndLoad(loaded)).getEdgeCount());
    }

    @Test
    void directedRoundTripKeepsEdgesAndReportsDirection() throws Exception {
        String id = createGraph(true);
        addEdges(id, """
                [{"source":"A","target":"B","weight":1},
                 {"source":"B","target":"A","weight":2},
                 {"source":"A","target":"A","weight":3}]""");
        long before = graph(id).getEdgeCount();

        mockMvc.perform(post("/api/graphs/{id}/save", id).param("filename", FILE))
                .andExpect(status().isOk());
        String body = mockMvc.perform(post("/api/graphs/load").param("filename", FILE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.directed").value(true))
                .andReturn().getResponse().getContentAsString();
        String loaded = objectMapper.readTree(body).get("id").asString();
        assertEquals(before, graph(loaded).getEdgeCount());
    }

    @Test
    void createReportsDirection() throws Exception {
        mockMvc.perform(post("/api/graphs").param("directed", "true"))
                .andExpect(jsonPath("$.directed").value(true));
        mockMvc.perform(post("/api/graphs/seed/random").param("nodes", "3").param("edges", "0"))
                .andExpect(jsonPath("$.directed").value(false));
    }

    @Test
    void edgesWithoutEndpointsAreRejectedAndNothingIsAdded() throws Exception {
        String id = createGraph(false);
        mockMvc.perform(post("/api/graphs/{id}/edges", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"source\":\"A\",\"target\":\"B\"},{\"target\":\"C\"}]"))
                .andExpect(status().isBadRequest());
        assertEquals(0, graph(id).getNodeCount());
    }

    @Test
    void nonFiniteWeightsAreRejected() throws Exception {
        String id = createGraph(false);
        mockMvc.perform(post("/api/graphs/{id}/edges", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"source\":\"A\",\"target\":\"B\",\"weight\":1e400}]"))
                .andExpect(status().isBadRequest());
        assertEquals(0, graph(id).getNodeCount());
    }

    @Test
    void malformedGraphFileIsABadRequest() throws Exception {
        Files.createDirectories(Path.of("graph-data"));
        Files.writeString(Path.of("graph-data", FILE), "{ not json");
        mockMvc.perform(post("/api/graphs/load").param("filename", FILE))
                .andExpect(status().isBadRequest());
    }

    @Test
    void undirectedEdgesAreListedOnceAcrossPages() throws Exception {
        String id = createGraph(false);
        addEdges(id, """
                [{"source":"A","target":"B","weight":1},
                 {"source":"A","target":"B","weight":2},
                 {"source":"C","target":"B","weight":3},
                 {"source":"C","target":"C","weight":4}]""");

        mockMvc.perform(get("/api/graphs/{id}/edges", id).param("page", "0").param("size", "3"))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].source.id").value("A"))
                .andExpect(jsonPath("$[0].target.id").value("B"))
                .andExpect(jsonPath("$[1].weight").value(2.0))
                .andExpect(jsonPath("$[2].source.id").value("B")) // B was added before C
                .andExpect(jsonPath("$[2].target.id").value("C"));
        mockMvc.perform(get("/api/graphs/{id}/edges", id).param("page", "1").param("size", "3"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].source.id").value("C"))
                .andExpect(jsonPath("$[0].target.id").value("C"));
        mockMvc.perform(get("/api/graphs/{id}/edges", id).param("page", "2").param("size", "3"))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void directedEdgesAreListedAsStored() throws Exception {
        String id = createGraph(true);
        addEdges(id, """
                [{"source":"A","target":"B"},{"source":"B","target":"A"},{"source":"A","target":"A"}]""");
        mockMvc.perform(get("/api/graphs/{id}/edges", id))
                .andExpect(jsonPath("$", hasSize(3)));
    }

    @Test
    void fileErrorsExplainThemselves() throws Exception {
        // A directory where the file should be: writing and reading it both fail with an I/O error
        Path blocked = Path.of("graph-data", FILE);
        Files.createDirectories(blocked);
        try {
            String id = createGraph(false);
            mockMvc.perform(post("/api/graphs/{id}/save", id).param("filename", FILE))
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().string("Could not write the file on the server."));
            mockMvc.perform(post("/api/graphs/load").param("filename", FILE))
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().string("Could not read the file on the server."));
        } finally {
            Files.delete(blocked);
        }
    }

    @Test
    void anUnreachableTargetCostsTheStringInfinity() throws Exception {
        // JSON has no Infinity literal: the cost must stay a string the frontend can read
        String id = createGraph(false);
        addEdges(id, "[{\"source\":\"A\",\"target\":\"B\"}]");
        mockMvc.perform(post("/api/graphs/{id}/nodes", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"Z\"}]"))
                .andExpect(status().isOk());
        String body = mockMvc.perform(post("/api/graphs/{id}/algorithms/shortest-path/dijkstra", id)
                        .param("source", "A").param("target", "Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.totalCost").value("Infinity"))
                .andExpect(jsonPath("$.result.pathNodeIds", hasSize(0)))
                .andReturn().getResponse().getContentAsString();
        objectMapper.readTree(body); // and the whole body is valid JSON
    }

    @Test
    void pageRankRejectsNaNDamping() throws Exception {
        String id = createGraph(false);
        addEdges(id, "[{\"source\":\"A\",\"target\":\"B\"}]");
        // NaN < 0 and NaN > 1 are both false, so a plain range check lets it through.
        mockMvc.perform(post("/api/graphs/{id}/algorithms/pagerank", id).param("dampingFactor", "NaN"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void seedMakesExactlyTheEdgesAskedFor() throws Exception {
        // With 2 nodes half the random picks used to be self-loops, which were dropped.
        String body = mockMvc.perform(post("/api/graphs/seed/random")
                        .param("nodes", "2").param("edges", "40"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = objectMapper.readTree(body).get("id").asString();
        mockMvc.perform(get("/api/graphs/{id}/edges", id).param("size", "1000"))
                .andExpect(jsonPath("$", hasSize(40)));

        mockMvc.perform(post("/api/graphs/seed/random").param("nodes", "1").param("edges", "3"))
                .andExpect(status().isBadRequest());
    }
}
