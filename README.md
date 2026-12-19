# Graph Algorithms

Nine graph algorithms written from scratch in Java, with a web frontend that
draws the graph and animates each one as it runs.

![UI](ui_preview.png)

## Algorithms

**Shortest path** — Dijkstra with a priority queue and early termination, and
A\* using Euclidean distance as the heuristic.

**Traversal** — BFS and DFS.

**Ranking** — PageRank, iterative, with a damping factor and a convergence
tolerance.

**Community** — Louvain local moving, with Leicht–Newman modularity for
directed graphs; results are deterministic.

**Centrality** — Closeness (Wasserman–Faust, so disconnected graphs still get
scores), and Betweenness via Brandes' algorithm for both
weighted and unweighted graphs.

Each one is a separate strategy class, so adding another means implementing the
interface and nothing else.

## Graph representation

Adjacency list with both outgoing and incoming edge indexes. Incoming matters
for PageRank and for reverse traversal — without it those turn into a full scan.

Backed by `ConcurrentHashMap` with a `ReentrantReadWriteLock`, so the algorithm
thread and the API thread can share one graph without stepping on each other.

Nodes and edges can be added or removed at runtime.

## Frontend

Vue 3 and Vite. Three columns — controls, an HTML5 canvas for the graph, and a
results panel. You pick an algorithm, it runs on the server, and the canvas
animates the traversal order or highlights the result set.

## Running it

```bash
./mvnw spring-boot:run     # backend
cd frontend && npm install && npm run dev
```
