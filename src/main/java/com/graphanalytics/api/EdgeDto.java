package com.graphanalytics.api;

import lombok.Data;

/** An edge as the API and saved files carry it. A missing weight means 1. */
@Data
public class EdgeDto {
    private String source;
    private String target;
    private double weight = 1.0;
}
