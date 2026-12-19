package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.GraphSnapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * Depth-first traversal using an explicit stack, so long chains of nodes
 * cannot overflow the thread's call stack. Visits nodes in the same order
 * as the textbook recursive version (neighbours in insertion order).
 */
public class DfsAlgorithm implements GraphAlgorithm<List<String>> {

    private final String sourceId;

    public DfsAlgorithm(String sourceId) {
        this.sourceId = sourceId;
    }

    @Override
    public List<String> execute(AdjacencyListGraph graph) {
        GraphSnapshot g = graph.snapshot();
        int source = g.indexOf(sourceId);
        List<String> order = new ArrayList<>();
        if (source < 0) {
            return order;
        }

        boolean[] visited = new boolean[g.n];
        // Each node is pushed at most once per incoming edge, plus the source.
        int[] stack = new int[g.entryCount() + 1];
        int top = 0;
        stack[top++] = source;

        while (top > 0) {
            int v = stack[--top];
            if (visited[v]) continue;
            visited[v] = true;
            order.add(g.ids[v]);

            // Push in reverse so the first neighbour is explored first.
            for (int e = g.outStart[v + 1] - 1; e >= g.outStart[v]; e--) {
                int w = g.outTarget[e];
                if (!visited[w]) {
                    stack[top++] = w;
                }
            }
        }
        return order;
    }
}
