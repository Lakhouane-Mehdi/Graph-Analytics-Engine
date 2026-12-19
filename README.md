# Graph Algorithms

Nine graph algorithms written from scratch in Java, with a web frontend that
draws the graph and highlights each result on it.

![Shortest path from N21 to N25, with edge weights and running totals](docs/screenshots/shortest-path.png)

| Communities | PageRank | Closeness centrality |
|---|---|---|
| ![Louvain communities, one colour each](docs/screenshots/communities.png) | ![PageRank scores as node size](docs/screenshots/pagerank.png) | ![Closeness centrality scores as node size](docs/screenshots/centrality.png) |

## Algorithms

**Shortest path** — Dijkstra with a priority queue and early termination, and
A\* using Euclidean distance as the heuristic.

**Traversal** — BFS and DFS.

**Ranking** — PageRank, iterative, with a damping factor and a convergence
tolerance.

**Community** — Multi-level Louvain (local moving, aggregation and a
refinement pass), with Leicht–Newman modularity for directed graphs; results
are deterministic.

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

Vue 3 and Vite. A top bar with the algorithm tabs and Run button, a parameters
panel, an HTML5 canvas for the graph, and a results panel. You pick an
algorithm, it runs on the server, and the canvas highlights the result: the
path with its edge weights, the visit order, scores as node size, or one colour
per community.

## Running it

```bash
./mvnw spring-boot:run     # backend
cd frontend && npm install && npm run dev
```

## API

Every endpoint lives under `/api/graphs`. With the backend running, the full
reference is at [localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html).
The responses below are real output for this small graph:

```text
A --1-- B --2-- C --1-- D        E (isolated)
 \_______4______/
```

**Create a graph and add edges.** Missing nodes are created on the fly.

```bash
curl -X POST "localhost:8080/api/graphs?directed=false"
# {"id":"a7ca4067-ed7a-4951-a68d-63cbdff47e2a"}

curl -X POST localhost:8080/api/graphs/$ID/edges -H 'Content-Type: application/json' -d '[
  {"source":"A","target":"B","weight":1}, {"source":"B","target":"C","weight":2},
  {"source":"A","target":"C","weight":4}, {"source":"C","target":"D","weight":1}]'
```

**Add nodes or set their properties.** A\* uses `x`/`y` for its estimate.

```bash
curl -X POST localhost:8080/api/graphs/$ID/nodes -H 'Content-Type: application/json' -d '[
  {"id":"A","properties":{"x":0,"y":0}}, {"id":"E","properties":{"label":"isolated"}}]'
```

**Run an algorithm.** Every result comes wrapped with its run time.

```bash
curl -X POST "localhost:8080/api/graphs/$ID/algorithms/shortest-path/dijkstra?source=A&target=D"
# {"result":{"pathNodeIds":["A","B","C","D"],"totalCost":4.0},"executionTimeMs":2}

curl -X POST "localhost:8080/api/graphs/$ID/algorithms/shortest-path/dijkstra?source=A&target=E"
# {"result":{"pathNodeIds":[],"totalCost":"Infinity"},"executionTimeMs":0}

curl -X POST localhost:8080/api/graphs/$ID/algorithms/community/louvain
# {"result":{"A":"A","B":"A","C":"A","D":"A","E":"E"},"executionTimeMs":1}

curl -X POST localhost:8080/api/graphs/$ID/algorithms/centrality/closeness
# {"result":{"A":0.28125,"B":0.375,"C":0.375,"D":0.28125,"E":0.0},"executionTimeMs":3}
```

| Algorithm | Endpoint (`POST`) | Parameters |
|---|---|---|
| Dijkstra, A\* | `/{id}/algorithms/shortest-path/dijkstra`, `.../astar` | `source`, `target` |
| BFS, DFS | `/{id}/algorithms/traversal/bfs`, `.../dfs` | `source` |
| PageRank | `/{id}/algorithms/pagerank` | `dampingFactor`, `maxIterations` (optional) |
| Louvain | `/{id}/algorithms/community/louvain` | |
| Closeness, Betweenness | `/{id}/algorithms/centrality/closeness`, `.../betweenness` | `weighted` (betweenness) |

**Read, save and delete.**

| Action | Request |
|---|---|
| Page through nodes or edges | `GET /{id}/nodes?page=0&size=100`, `GET /{id}/edges?...` (size up to 1000) |
| Save to / load from a file | `POST /{id}/save?filename=g.json`, `POST /load?filename=g.json` |
| Generate a random graph | `POST /seed/random?nodes=100&edges=300` |
| Delete a graph | `DELETE /{id}` → `204`, or `404` if it doesn't exist |

Graphs live in memory. Ones idle for 60 minutes are dropped when a new graph
is created, and at most 100 are kept (`app.graphs.idle-ttl-minutes`,
`app.graphs.max-count`). Bad input returns `400` with a plain-text message,
for example `Graph not found: nope`.

## License

[MIT](LICENSE)
