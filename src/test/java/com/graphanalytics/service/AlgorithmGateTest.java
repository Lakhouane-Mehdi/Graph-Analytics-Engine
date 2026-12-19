package com.graphanalytics.service;

import com.graphanalytics.algorithm.AlgorithmTimeoutException;
import com.graphanalytics.controller.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AlgorithmGateTest {

    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /** Occupies one slot of the gate until release is counted down. */
    private Future<String> hold(AlgorithmGate gate, CountDownLatch inside, CountDownLatch release) {
        return pool.submit(() -> gate.run(deadline -> {
            inside.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return "held";
        }));
    }

    @Test
    void turnsCallersAwayWhenEverySlotStaysTaken() throws Exception {
        AlgorithmGate gate = new AlgorithmGate(Duration.ZERO, 1, Duration.ofMillis(50));
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        Future<String> holder = hold(gate, inside, release);
        assertTrue(inside.await(5, TimeUnit.SECONDS));

        ServerBusyException busy = assertThrows(ServerBusyException.class, () -> gate.run(d -> "late"));
        assertEquals(Duration.ofSeconds(1), busy.getRetryAfter()); // never less than a second

        release.countDown();
        assertEquals("held", holder.get(5, TimeUnit.SECONDS));
        assertEquals("next", gate.run(d -> "next")); // the slot came back
    }

    @Test
    void aWaitingCallerGetsTheSlotWhenItFrees() throws Exception {
        AlgorithmGate gate = new AlgorithmGate(Duration.ZERO, 1, Duration.ofSeconds(5));
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        hold(gate, inside, release);
        assertTrue(inside.await(5, TimeUnit.SECONDS));

        Future<String> waiter = pool.submit(() -> gate.run(d -> "waited"));
        Thread.sleep(100);
        assertFalse(waiter.isDone()); // queued, not rejected
        release.countDown();
        assertEquals("waited", waiter.get(5, TimeUnit.SECONDS));
    }

    @Test
    void runsUpToTheCapAtOnce() throws Exception {
        AlgorithmGate gate = new AlgorithmGate(Duration.ZERO, 2, Duration.ZERO);
        CountDownLatch inside = new CountDownLatch(2), release = new CountDownLatch(1);
        hold(gate, inside, release);
        hold(gate, inside, release);
        assertTrue(inside.await(5, TimeUnit.SECONDS)); // both are running together
        assertThrows(ServerBusyException.class, () -> gate.run(d -> "third"));
        release.countDown();
    }

    @Test
    void theTimeLimitStartsOnlyOnceARunHasASlot() throws Exception {
        AlgorithmGate gate = new AlgorithmGate(Duration.ofMillis(200), 1, Duration.ofSeconds(5));
        CountDownLatch inside = new CountDownLatch(1), release = new CountDownLatch(1);
        hold(gate, inside, release);
        assertTrue(inside.await(5, TimeUnit.SECONDS));

        Future<String> waiter = pool.submit(() -> gate.run(deadline -> {
            deadline.check(); // waited 300 ms in the queue, but its own 200 ms only start now
            return "in time";
        }));
        Thread.sleep(300);
        release.countDown();
        assertEquals("in time", waiter.get(5, TimeUnit.SECONDS));
    }

    @Test
    void aFailedRunGivesItsSlotBack() {
        AlgorithmGate gate = new AlgorithmGate(Duration.ZERO, 1, Duration.ZERO);
        assertThrows(AlgorithmTimeoutException.class, () -> gate.run(d -> {
            throw new AlgorithmTimeoutException(Duration.ofSeconds(1));
        }));
        assertEquals("ok", gate.run(d -> "ok"));
    }

    @Test
    void busyMapsTo503WithRetryAfter() {
        ResponseEntity<String> response =
                new GlobalExceptionHandler().handleBusy(new ServerBusyException(Duration.ofSeconds(5)));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("5", response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertNotNull(response.getBody());
    }
}
