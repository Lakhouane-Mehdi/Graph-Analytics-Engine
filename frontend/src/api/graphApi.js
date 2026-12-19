// Every call to the backend's /api/graphs endpoints. Components never build URLs themselves.
import axios from 'axios';

// Same origin by default: Vite proxies it in dev, Spring serves the page in Docker.
export const API_BASE = import.meta.env.VITE_API_BASE || '/api/graphs';

const PAGE_SIZE = 1000;  // the API's maximum page size
const NODE_BATCH = 5000; // under the API's 10000 nodes per request

const ALGORITHM_PATHS = {
    dijkstra: 'shortest-path/dijkstra',
    astar: 'shortest-path/astar',
    bfs: 'traversal/bfs',
    dfs: 'traversal/dfs',
    pagerank: 'pagerank',
    louvain: 'community/louvain',
    closeness: 'centrality/closeness',
    betweenness: 'centrality/betweenness',
};

/** @returns {Promise<{id: string, directed: boolean}>} */
export const createGraph = async (directed) =>
    (await axios.post(`${API_BASE}?directed=${directed}`)).data;

/** @returns {Promise<{id: string, directed: boolean}>} */
export const seedRandomGraph = async (directed, nodes = 30, edges = 60) =>
    (await axios.post(`${API_BASE}/seed/random?nodes=${nodes}&edges=${edges}&directed=${directed}`)).data;

export const deleteGraph = (id) => axios.delete(`${API_BASE}/${id}`);

/** For pagehide: an axios request can't outlive the page, a keepalive fetch can. */
export const deleteGraphOnUnload = (id) => {
    try {
        fetch(`${API_BASE}/${id}`, { method: 'DELETE', keepalive: true }).catch(() => {});
    } catch { /* fetch unavailable */ }
};

/** Creates or updates nodes, in batches the API accepts. */
export const upsertNodes = async (graphId, nodes) => {
    for (let i = 0; i < nodes.length; i += NODE_BATCH) {
        await axios.post(`${API_BASE}/${graphId}/nodes`, nodes.slice(i, i + NODE_BATCH));
    }
};

export const addEdges = (graphId, edges) => axios.post(`${API_BASE}/${graphId}/edges`, edges);

/** Every node or edge of a graph: the API pages them, so fetch until a short page comes back. */
export const fetchAll = async (graphId, resource) => {
    const all = [];
    for (let page = 0; ; page++) {
        const res = await axios.get(`${API_BASE}/${graphId}/${resource}`, { params: { page, size: PAGE_SIZE } });
        const batch = res.data || [];
        all.push(...batch);
        if (batch.length < PAGE_SIZE) return all;
    }
};

/**
 * Runs an algorithm. Options: source and target for paths and traversals,
 * dampingFactor and maxIterations for PageRank, weighted for betweenness.
 * @returns {Promise<{result: any, executionTimeMs: number}>}
 */
export const runAlgorithm = async (graphId, algo, { source, target, dampingFactor, maxIterations, weighted } = {}) => {
    const params = new URLSearchParams();
    if (algo === 'dijkstra' || algo === 'astar') { params.set('source', source); params.set('target', target); }
    else if (algo === 'bfs' || algo === 'dfs') { params.set('source', source); }
    else if (algo === 'pagerank') {
        if (dampingFactor != null) params.set('dampingFactor', dampingFactor);
        if (maxIterations != null) params.set('maxIterations', maxIterations);
    }
    else if (algo === 'betweenness') { params.set('weighted', !!weighted); }

    const query = params.toString();
    const url = `${API_BASE}/${graphId}/algorithms/${ALGORITHM_PATHS[algo]}${query ? '?' + query : ''}`;
    return (await axios.post(url)).data;
};

export const saveGraph = (graphId, filename) =>
    axios.post(`${API_BASE}/${graphId}/save?filename=${encodeURIComponent(filename)}`);

/** @returns {Promise<{id: string, directed: boolean}>} */
export const loadGraph = async (filename) =>
    (await axios.post(`${API_BASE}/load?filename=${encodeURIComponent(filename)}`)).data;
