# Graph Algorithms

Nine graph algorithms written from scratch in Java, with a web frontend that
draws the graph and highlights each result on it.

Made and developed by **Mehdi Lakhouane**.

![Shortest path from N0 to N20, with edge weights and running totals](docs/screenshots/shortest-path.png)

| Communities | PageRank |
|---|---|
| ![Multi-level Louvain communities, one colour each](docs/screenshots/communities.png) | ![PageRank scores as node size](docs/screenshots/pagerank.png) |
| **Closeness centrality** | **Directed graph** |
| ![Closeness centrality scores as node size](docs/screenshots/centrality.png) | ![Shortest path on a directed graph, following the arrows](docs/screenshots/directed.png) |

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

Adjacency lists in primitive arrays. Each node gets a dense index, and its edges
live in a growable `int[]` of neighbours next to a `double[]` of weights: 12
bytes per stored edge and no object per edge. Directed graphs keep the same for
incoming edges, which PageRank needs; undirected graphs store each edge both
ways, so their outgoing lists already serve as incoming ones.

Algorithms don't read the live graph. Each run takes a snapshot in compressed
sparse rows (one copy under a read lock), then works on node indexes and
plain arrays, so it sees one consistent graph while the API keeps changing it.
The service takes that snapshot once per request, checks it (not empty, no
negative weights where they matter) and runs the algorithm on the same copy.

Nodes and edges can be added or removed at runtime.

## Performance

[JMH](https://github.com/openjdk/jmh) benchmarks on seeded random graphs with
about 5 edges per node, before and after moving from one `Edge` object per edge
to the array storage above. Average time per run in milliseconds; the error is
JMH's 99.9% interval.

| Algorithm | 1,000 nodes, before | after | 10,000 nodes, before | after |
|---|---:|---:|---:|---:|
| Dijkstra | 0.63 ± 0.16 | **0.27** ± 0.08 | 9.7 ± 5.5 | **3.5** ± 1.1 |
| A\* | 0.69 ± 0.16 | **0.36** ± 0.08 | 11.4 ± 2.8 | **9.5** ± 9.3 |
| BFS | 0.21 ± 0.03 | **0.08** ± 0.03 | 6.8 ± 2.4 | **1.4** ± 0.2 |
| DFS | 0.35 ± 0.07 | **0.14** ± 0.06 | 8.7 ± 3.1 | **2.2** ± 0.2 |
| PageRank | 32.2 ± 4.7 | **0.51** ± 0.18 | 872 ± 807 | **8.3** ± 0.7 |
| Louvain | 7.0 ± 2.6 | 7.5 ± 0.4 | 98 ± 19 | 108 ± 9 |
| Closeness | 602 ± 85 | **254** ± 19 | | |
| Betweenness (weighted) | 941 ± 161 | **316** ± 27 | | |
| Build the graph | 0.92 ± 0.06 | 0.69 ± 0.03 | 13.8 ± 3.2 | 13.1 ± 3.3 |

Closeness and betweenness run a search from every node, so they only run on
the smaller graph. Louvain already worked on its own arrays, so it doesn't
change.

Those per-node searches are independent, so closeness and betweenness now also
spread them over all cores. Sources are split into fixed chunks and the chunk
results are combined in order, so scores are identical to a single-threaded run.

| Algorithm | 1,000 nodes, one thread | all cores | 10,000 nodes, one thread | all cores |
|---|---:|---:|---:|---:|
| Closeness | 254 ms | **39 ms** | 46.4 s | **4.5 s** |
| Betweenness (weighted) | 316 ms | **44 ms** | 30.5 s | **4.7 s** |

The 1,000-node figures are JMH averages; the 10,000-node ones are single timed
runs.

Memory, from a live-object heap histogram, for 100,000 nodes with coordinates
and 500,000 undirected edges: **97.9 MB before, 57.6 MB after**. The edges
themselves went from 50 MB to 18 MB; most of what remains is each node's
property map.

Measured on an Intel Core i5-11400H laptop (6 cores, 16 GB), Temurin JDK 21,
one fork, 3 warm-up and 5 measured iterations. To run them yourself:

```bash
./mvnw -P bench test-compile exec:exec                        # all benchmarks
./mvnw -P bench test-compile exec:exec -Djmh.args="dijkstra"  # just one
java -cp "target/classes:target/test-classes" com.graphanalytics.benchmark.GraphFootprint
```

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

Then open [localhost:5173](http://localhost:5173); Vite forwards `/api` to the
backend.

Or skip the build and run the published image (amd64 and arm64) at
[localhost:8080](http://localhost:8080):

```bash
docker run -p 8080:8080 -v graph-data:/app/graph-data ghcr.io/lakhouane-mehdi/graph-analytics-engine
```

Or build and run both in one container from the source:

```bash
docker compose up --build
```

Saved graphs go to a `graph-data` volume, so they survive rebuilding the
container. CI builds this image, saves a graph, recreates the container and
loads it back, then runs browser tests against it with Playwright: shortest
path, communities, rankings, a directed graph, adding a node, save and load.
Any browser console error fails them. To run them locally against a running
app: `cd frontend && npm run test:e2e` (`E2E_CHANNEL=msedge` or `chrome` reuses
an installed browser).

Pushing a version tag (`git tag v1.2.3 && git push origin v1.2.3`) builds the
image, smoke-tests it, pushes it to `ghcr.io` as `1.2.3`, `1.2` and `latest`,
and creates a GitHub Release with notes.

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
# {"id":"a7ca4067-ed7a-4951-a68d-63cbdff47e2a","directed":false}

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
| Page through nodes or edges | `GET /{id}/nodes?page=0&size=100`, `GET /{id}/edges?...` (size up to 1000; an undirected edge is listed once) |
| Save to / load from a file | `POST /{id}/save?filename=g.json`, `POST /load?filename=g.json` |
| Generate a random graph | `POST /seed/random?nodes=100&edges=300` |
| Delete a graph | `DELETE /{id}` → `204`, or `404` if it doesn't exist |

Graphs live in memory. Ones idle for 60 minutes are dropped when a new graph
is created, and at most 100 are kept (`app.graphs.idle-ttl-minutes`,
`app.graphs.max-count`). One graph holds at most 100,000 nodes and 500,000
edges (`app.graphs.max-nodes`, `app.graphs.max-edges`; an undirected edge
counts once); a request, seed or file load that would pass either is refused
whole with `400`. PageRank, Louvain, closeness and betweenness stop
after 30 seconds and return `422` with a message (`app.algorithms.time-limit`,
e.g. `5s`; `0` turns it off); they check the clock between source nodes and
iterations, so even a parallel run stops within milliseconds of the limit.
At most 2 of those run at once (`app.algorithms.max-concurrent`), since
closeness and betweenness already use every core; further requests wait up to
5 seconds for a slot (`app.algorithms.queue-wait`), then get `503` with a
`Retry-After` header. The time limit starts once a request has a slot.
Shortest paths and traversals are single passes and have neither limit.
Bad input returns `400` with a plain-text message,
for example `Graph not found: nope`.

## Author

Made and developed by **Mehdi Lakhouane**.

## License

[MIT](LICENSE)
