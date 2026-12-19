package com.graphanalytics.api;

import lombok.Data;

import java.util.List;

/** The JSON layout of a saved graph file. */
@Data
public class GraphFileDto {
    private boolean directed;
    private List<NodeDto> nodes;
    private List<EdgeDto> edges;
}
