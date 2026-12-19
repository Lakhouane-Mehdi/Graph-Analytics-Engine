package com.graphanalytics.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.service.GraphService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
        return objectMapper.readTree(body).get("id").asText();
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
        return objectMapper.readTree(body).get("id").asText();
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
        String loaded = objectMapper.readTree(body).get("id").asText();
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
}
