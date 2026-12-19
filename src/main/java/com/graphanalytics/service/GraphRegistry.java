package com.graphanalytics.service;

import com.graphanalytics.domain.AdjacencyListGraph;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** The graphs held in memory: creates, finds and deletes them, and drops idle ones. */
@Service
public class GraphRegistry {

    /** A stored graph plus the last time anyone used it, for idle expiry and LRU eviction. */
    private static final class Entry {
        final AdjacencyListGraph graph;
        volatile long lastAccess;

        Entry(AdjacencyListGraph graph, long now) {
            this.graph = graph;
            this.lastAccess = now;
        }
    }

    private final Map<String, Entry> graphs = new ConcurrentHashMap<>();
    private final int maxGraphs;
    private final long idleTtlMillis;
    private final LongSupplier clock;

    @Autowired
    public GraphRegistry(@Value("${app.graphs.max-count:100}") int maxGraphs,
                         @Value("${app.graphs.idle-ttl-minutes:60}") long idleTtlMinutes) {
        this(maxGraphs, Duration.ofMinutes(idleTtlMinutes).toMillis(), System::currentTimeMillis);
    }

    GraphRegistry(int maxGraphs, long idleTtlMillis, LongSupplier clock) {
        if (maxGraphs < 1) {
            throw new IllegalArgumentException("app.graphs.max-count must be at least 1.");
        }
        this.maxGraphs = maxGraphs;
        this.idleTtlMillis = idleTtlMillis;
        this.clock = clock;
    }

    public String createGraph(boolean isDirected) {
        String id = UUID.randomUUID().toString();
        graphs.put(id, new Entry(new AdjacencyListGraph(isDirected), clock.getAsLong()));
        evict(id);
        return id;
    }

    /** Removes a graph. Returns false if it did not exist. */
    public boolean deleteGraph(String id) {
        return graphs.remove(id) != null;
    }

    public int graphCount() {
        return graphs.size();
    }

    /**
     * Drops graphs idle longer than the TTL, then the least recently used ones
     * until at most maxGraphs remain. The graph just created is never dropped.
     */
    private synchronized void evict(String keepId) {
        long now = clock.getAsLong();
        if (idleTtlMillis > 0) {
            graphs.entrySet().removeIf(e ->
                    !e.getKey().equals(keepId) && now - e.getValue().lastAccess > idleTtlMillis);
        }
        while (graphs.size() > maxGraphs) {
            String oldest = null;
            long oldestAccess = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> e : graphs.entrySet()) {
                if (!e.getKey().equals(keepId) && e.getValue().lastAccess < oldestAccess) {
                    oldest = e.getKey();
                    oldestAccess = e.getValue().lastAccess;
                }
            }
            if (oldest == null) {
                break;
            }
            graphs.remove(oldest);
        }
    }

    public AdjacencyListGraph getGraph(String id) {
        Entry entry = graphs.get(id);
        if (entry == null) {
            return null;
        }
        entry.lastAccess = clock.getAsLong();
        return entry.graph;
    }

    /** The graph with this id; a missing one is a 400 for the caller. */
    public AdjacencyListGraph getOrThrow(String id) {
        AdjacencyListGraph graph = getGraph(id);
        if (graph == null) {
            throw new IllegalArgumentException("Graph not found: " + id);
        }
        return graph;
    }

    public boolean isDirected(String id) {
        return getOrThrow(id).isDirected();
    }
}
