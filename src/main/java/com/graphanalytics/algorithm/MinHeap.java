package com.graphanalytics.algorithm;

import java.util.Arrays;

/**
 * Binary min-heap of (priority, node index) pairs in two primitive arrays, for Dijkstra-style
 * searches. Duplicates are allowed: callers skip entries for nodes already settled.
 * Equal priorities come out by smallest node index, so results don't depend on heap history.
 */
final class MinHeap {

    private double[] keys;
    private int[] values;
    private int size;

    MinHeap(int capacity) {
        keys = new double[Math.max(4, capacity)];
        values = new int[keys.length];
    }

    /** Empties the heap, keeping its arrays for reuse. */
    void clear() {
        size = 0;
    }

    boolean isEmpty() {
        return size == 0;
    }

    /** Priority of the smallest entry. */
    double peekKey() {
        return keys[0];
    }

    void push(double key, int value) {
        if (size == keys.length) {
            keys = Arrays.copyOf(keys, size * 2);
            values = Arrays.copyOf(values, size * 2);
        }
        int i = size++;
        while (i > 0) {
            int parent = (i - 1) >>> 1;
            if (!less(key, value, keys[parent], values[parent])) break;
            keys[i] = keys[parent];
            values[i] = values[parent];
            i = parent;
        }
        keys[i] = key;
        values[i] = value;
    }

    /** Removes the smallest entry and returns its node index. */
    int pop() {
        int top = values[0];
        size--;
        if (size > 0) {
            double key = keys[size];
            int value = values[size];
            int i = 0;
            while (true) {
                int child = 2 * i + 1;
                if (child >= size) break;
                if (child + 1 < size && less(keys[child + 1], values[child + 1], keys[child], values[child])) {
                    child++;
                }
                if (!less(keys[child], values[child], key, value)) break;
                keys[i] = keys[child];
                values[i] = values[child];
                i = child;
            }
            keys[i] = key;
            values[i] = value;
        }
        return top;
    }

    private static boolean less(double k1, int v1, double k2, int v2) {
        return k1 < k2 || (k1 == k2 && v1 < v2);
    }
}
