package com.graphanalytics.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** One graph can't grow without bound, however many requests it takes. */
@SpringBootTest(properties = {"app.graphs.max-nodes=4", "app.graphs.max-edges=3"})
@AutoConfigureMockMvc
@SuppressWarnings("null")
class GraphSizeLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String createGraph() throws Exception {
        String body = mockMvc.perform(post("/api/graphs")).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asString();
    }

    private org.springframework.test.web.servlet.ResultActions send(String id, String what, String json) throws Exception {
        return mockMvc.perform(post("/api/graphs/{id}/" + what, id).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void edgesStopAtTheLimitAcrossRequests() throws Exception {
        String id = createGraph();
        send(id, "edges", "[{\"source\":\"A\",\"target\":\"B\"},{\"source\":\"B\",\"target\":\"C\"}]")
                .andExpect(status().isOk());
        send(id, "edges", "[{\"source\":\"C\",\"target\":\"A\"}]").andExpect(status().isOk()); // 3 of 3
        send(id, "edges", "[{\"source\":\"A\",\"target\":\"C\"}]")
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("3 edges")));
        // Rejected as a whole: nothing from the refused request was added
        mockMvc.perform(get("/api/graphs/{id}/edges", id)).andExpect(jsonPath("$", hasSize(3)));
    }

    @Test
    void nodesStopAtTheLimitWhetherAddedDirectlyOrByEdges() throws Exception {
        String id = createGraph();
        send(id, "nodes", "[{\"id\":\"A\"},{\"id\":\"B\"},{\"id\":\"C\"}]").andExpect(status().isOk());
        send(id, "nodes", "[{\"id\":\"A\",\"properties\":{\"x\":1}}]").andExpect(status().isOk()); // existing: fine
        send(id, "edges", "[{\"source\":\"D\",\"target\":\"E\"}]")                                 // 5 > 4
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("4 nodes")));
        send(id, "nodes", "[{\"id\":\"D\"},{\"id\":\"E\"}]").andExpect(status().isBadRequest());
        send(id, "nodes", "[{\"id\":\"D\"}]").andExpect(status().isOk());                          // 4 of 4
    }

    @Test
    void seedingAndLoadingRespectTheLimitsToo() throws Exception {
        mockMvc.perform(post("/api/graphs/seed/random").param("nodes", "5").param("edges", "0"))
                .andExpect(status().isBadRequest());

        Files.createDirectories(Path.of("graph-data"));
        Path file = Path.of("graph-data", "too-big-test.json");
        Files.writeString(file, "{\"directed\":false,\"nodes\":[{\"id\":\"A\"},{\"id\":\"B\"},{\"id\":\"C\"},"
                + "{\"id\":\"D\"},{\"id\":\"E\"}],\"edges\":[]}");
        try {
            mockMvc.perform(post("/api/graphs/load").param("filename", "too-big-test.json"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().string(containsString("4 nodes")));
        } finally {
            Files.delete(file);
        }
    }
}
