package com.graphanalytics.algorithm;

import com.graphanalytics.domain.AdjacencyListGraph;
import com.graphanalytics.domain.Edge;

import java.util.*;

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
        List<String> order = new ArrayList<>();
        if (graph.getNode(sourceId).isEmpty()) {
            return order;
        }

        Set<String> visited = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(sourceId);

        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (!visited.add(current)) {
                continue;
            }
            order.add(current);

            List<Edge> edges = new ArrayList<>(graph.getEdges(current));
            // Push in reverse so the first neighbour is explored first.
            for (int i = edges.size() - 1; i >= 0; i--) {
                String next = edges.get(i).getTarget().getId();
                if (!visited.contains(next)) {
                    stack.push(next);
                }
            }
        }
        return order;
    }
}
