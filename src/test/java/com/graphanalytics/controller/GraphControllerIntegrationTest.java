package com.graphanalytics.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphanalytics.service.GraphService.EdgeDto;
import com.graphanalytics.service.GraphService.NodeDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class GraphControllerIntegrationTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private ObjectMapper objectMapper;

        @Test
        @SuppressWarnings("null")
        void testCreateGraphAndRunDijkstra() throws Exception {
                // 1. Create Graph
                String responseContent = mockMvc.perform(post("/api/graphs?directed=false"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.id").exists())
                                .andReturn().getResponse().getContentAsString();

                String graphId = objectMapper.readTree(responseContent).get("id").asText();

                // 2. Add Edges
                EdgeDto e1 = new EdgeDto();
                e1.setSource("A");
                e1.setTarget("B");
                e1.setWeight(1.0);
                EdgeDto e2 = new EdgeDto();
                e2.setSource("B");
                e2.setTarget("C");
                e2.setWeight(2.0);
                EdgeDto e3 = new EdgeDto();
                e3.setSource("A");
                e3.setTarget("C");
                e3.setWeight(4.0);
                List<EdgeDto> edges = List.of(e1, e2, e3);

                String jsonContent = objectMapper.writeValueAsString(edges);
                if (jsonContent != null) {
                        mockMvc.perform(post("/api/graphs/{id}/edges", graphId)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(jsonContent))
                                        .andExpect(status().isOk());
                }

                // 3. Run Dijkstra
                mockMvc.perform(post("/api/graphs/{id}/algorithms/shortest-path/dijkstra", graphId)
                                .param("source", "A")
                                .param("target", "C"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.result.totalCost").value(3.0))
                                .andExpect(jsonPath("$.result.pathNodeIds[0]").value("A"))
                                .andExpect(jsonPath("$.result.pathNodeIds[1]").value("B"))
                                .andExpect(jsonPath("$.result.pathNodeIds[2]").value("C"))
                                .andExpect(jsonPath("$.executionTimeMs").exists());
        }

        @Test
        void testDeleteGraph() throws Exception {
                String graphId = createGraph();

                mockMvc.perform(delete("/api/graphs/{id}", graphId))
                                .andExpect(status().isNoContent());
                mockMvc.perform(get("/api/graphs/{id}/nodes", graphId))
                                .andExpect(status().isBadRequest());
                mockMvc.perform(delete("/api/graphs/{id}", graphId))
                                .andExpect(status().isNotFound());
        }

        @Test
        @SuppressWarnings("null")
        void testClosenessAndLouvainRejectNegativeWeights() throws Exception {
                String graphId = createGraph();
                mockMvc.perform(post("/api/graphs/{id}/edges", graphId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(List.of(edge("A", "B", -1), edge("B", "C", 1)))))
                                .andExpect(status().isOk());

                for (String algorithm : List.of("centrality/closeness", "community/louvain")) {
                        mockMvc.perform(post("/api/graphs/{id}/algorithms/" + algorithm, graphId))
                                        .andExpect(status().isBadRequest())
                                        .andExpect(content().string(org.hamcrest.Matchers.containsString("negative edge weights")));
                }
        }

        private String createGraph() throws Exception {
                String body = mockMvc.perform(post("/api/graphs?directed=false"))
                                .andExpect(status().isOk())
                                .andReturn().getResponse().getContentAsString();
                return objectMapper.readTree(body).get("id").asText();
        }

        private static NodeDto node(String id, double x, double y) {
                NodeDto n = new NodeDto();
                n.setId(id);
                n.setProperties(Map.of("x", x, "y", y));
                return n;
        }

        private static EdgeDto edge(String source, String target, double weight) {
                EdgeDto e = new EdgeDto();
                e.setSource(source);
                e.setTarget(target);
                e.setWeight(weight);
                return e;
        }

        @Test
        @SuppressWarnings("null")
        void testUpsertNodesCreatesIsolatedNodesWithCoordinates() throws Exception {
                String graphId = createGraph();

                mockMvc.perform(post("/api/graphs/{id}/nodes", graphId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(List.of(node("Lonely", 12.5, -3.0)))))
                                .andExpect(status().isOk());

                mockMvc.perform(get("/api/graphs/{id}/nodes", graphId))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.length()").value(1))
                                .andExpect(jsonPath("$[0].id").value("Lonely"))
                                .andExpect(jsonPath("$[0].properties.x").value(12.5))
                                .andExpect(jsonPath("$[0].properties.y").value(-3.0));
        }

        @Test
        @SuppressWarnings("null")
        void testUpsertNodesRejectsMissingId() throws Exception {
                String graphId = createGraph();

                mockMvc.perform(post("/api/graphs/{id}/nodes", graphId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("[{\"properties\":{\"x\":1}}]"))
                                .andExpect(status().isBadRequest());
        }

        @Test
        @SuppressWarnings("null")
        void testAStarUsesCoordinatesAndStaysOptimal() throws Exception {
                String graphId = createGraph();

                mockMvc.perform(post("/api/graphs/{id}/nodes", graphId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(List.of(
                                                node("A", 0, 0), node("B", 0, 100), node("C", 10, 0)))))
                                .andExpect(status().isOk());

                mockMvc.perform(post("/api/graphs/{id}/edges", graphId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(List.of(
                                                edge("A", "C", 5.0), edge("A", "B", 1.0), edge("B", "C", 1.0)))))
                                .andExpect(status().isOk());

                mockMvc.perform(post("/api/graphs/{id}/algorithms/shortest-path/astar", graphId)
                                .param("source", "A")
                                .param("target", "C"))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.result.totalCost").value(2.0))
                                .andExpect(jsonPath("$.result.pathNodeIds[1]").value("B"));
        }
}
