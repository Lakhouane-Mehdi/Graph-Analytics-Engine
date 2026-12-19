package com.graphanalytics.domain;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

@Data
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Node {

    @EqualsAndHashCode.Include
    private String id;

    // Additional properties useful for some algorithms (e.g. coordinates for A*).
    // Concurrent: API requests update them while algorithms and saves read them.
    private Map<String, Object> properties = new ConcurrentHashMap<>();

    public Node(String id) {
        this.id = id;
    }

    /** Sets a property; a null value removes it. */
    public void addProperty(String key, Object value) {
        if (value == null) {
            properties.remove(key);
        } else {
            properties.put(key, value);
        }
    }

    /** Applies each entry with {@link #addProperty}; null removes a property. */
    public void mergeProperties(Map<String, Object> updates) {
        if (updates != null) {
            updates.forEach(this::addProperty);
        }
    }

    public Object getProperty(String key) {
        return properties.get(key);
    }
}
