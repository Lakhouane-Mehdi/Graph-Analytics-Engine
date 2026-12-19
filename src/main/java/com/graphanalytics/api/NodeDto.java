package com.graphanalytics.api;

import lombok.Data;

import java.util.Map;

/** A node as the API and saved files carry it: an id plus free-form properties (x, y, label...). */
@Data
public class NodeDto {
    private String id;
    private Map<String, Object> properties;
}
