package com.graphanalytics.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class GraphRegistryTest {

    private final AtomicLong now = new AtomicLong(1_000);

    @Test
    void dropsLeastRecentlyUsedBeyondMaxCount() {
        GraphRegistry service = new GraphRegistry(2, 0, now::get);

        String a = service.createGraph(false);
        now.addAndGet(10);
        String b = service.createGraph(false);
        now.addAndGet(10);
        service.getGraph(a); // a is now more recent than b
        now.addAndGet(10);
        String c = service.createGraph(false);

        assertEquals(2, service.graphCount());
        assertNotNull(service.getGraph(a));
        assertNull(service.getGraph(b));
        assertNotNull(service.getGraph(c));
    }

    @Test
    void dropsIdleGraphsWhenANewOneIsCreated() {
        GraphRegistry service = new GraphRegistry(100, 60_000, now::get);

        String old = service.createGraph(false);
        now.addAndGet(30_000);
        String recent = service.createGraph(false);
        now.addAndGet(40_000); // old idle 70s, recent idle 40s
        String fresh = service.createGraph(false);

        assertNull(service.getGraph(old));
        assertNotNull(service.getGraph(recent));
        assertNotNull(service.getGraph(fresh));
    }

    @Test
    void deleteRemovesGraph() {
        GraphRegistry service = new GraphRegistry(10, 0, now::get);
        String id = service.createGraph(true);

        assertTrue(service.deleteGraph(id));
        assertNull(service.getGraph(id));
        assertFalse(service.deleteGraph(id));
    }
}
