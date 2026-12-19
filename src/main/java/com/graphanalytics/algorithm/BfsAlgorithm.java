package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.ArrayList;
import java.util.List;

/** Breadth-first traversal; returns node ids in visit order. */
public class BfsAlgorithm implements GraphAlgorithm<List<String>> {

    private final String sourceId;

    public BfsAlgorithm(String sourceId) {
        this.sourceId = sourceId;
    }

    @Override
    public List<String> execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int source = g.indexOf(sourceId);
        List<String> result = new ArrayList<>();
        if (source < 0) {
            return result;
        }

        boolean[] visited = new boolean[g.n];
        int[] queue = new int[g.n];
        int head = 0, tail = 0;
        queue[tail++] = source;
        visited[source] = true;

        while (head < tail) {
            int v = queue[head++];
            result.add(g.ids[v]);
            for (int e = g.outStart[v]; e < g.outStart[v + 1]; e++) {
                int w = g.outTarget[e];
                if (!visited[w]) {
                    visited[w] = true;
                    queue[tail++] = w;
                }
            }
        }
        return result;
    }
}
