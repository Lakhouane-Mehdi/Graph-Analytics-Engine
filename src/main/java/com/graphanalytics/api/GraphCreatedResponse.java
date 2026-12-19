package com.graphanalytics.api;

/** Returned when a graph is created, seeded or loaded. */
public record GraphCreatedResponse(String id, boolean directed) {
}
