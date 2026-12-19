package com.graphanalytics.api;

/** An algorithm's result with how long it took. */
public record AlgorithmResultWrapper<T>(T result, long executionTimeMs) {
}
