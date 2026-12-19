package com.graphanalytics.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.algorithms.time-limit=1ms")
@AutoConfigureMockMvc
@SuppressWarnings("null")
class AlgorithmTimeLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void slowAlgorithmsReturn422AndPathsStillWork() throws Exception {
        String body = mockMvc.perform(post("/api/graphs/seed/random")
                        .param("nodes", "3000").param("edges", "15000"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String id = objectMapper.readTree(body).get("id").asText();

        for (String algorithm : new String[]{"centrality/closeness", "centrality/betweenness"}) {
            mockMvc.perform(post("/api/graphs/{id}/algorithms/" + algorithm, id))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(content().string(containsString("1 ms time limit")));
        }

        // Single-pass algorithms have no limit
        mockMvc.perform(post("/api/graphs/{id}/algorithms/traversal/bfs", id).param("source", "N0"))
                .andExpect(status().isOk());
    }
}
