package com.graphanalytics.algorithm;

import com.graphanalytics.domain.GraphSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Shared helpers for the shortest-path algorithms. */
final class PathSupport {

    private PathSupport() {
    }

    static PathResult unreachable() {
        return new PathResult(Collections.emptyList(), Double.POSITIVE_INFINITY);
    }

    /** Walks the previous[] links back from target and returns the path with its cost. */
    static PathResult path(GraphSnapshot g, int[] previous, int target, double cost) {
        List<String> path = new ArrayList<>();
        for (int v = target; v != -1; v = previous[v]) {
            path.add(g.ids[v]);
        }
        Collections.reverse(path);
        return new PathResult(path, cost);
    }
}
