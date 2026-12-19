// Turns an algorithm's API result into what the canvas draws and the results panel lists.
import { lineKey } from './edges.js';

const COMMUNITY_COLORS = ['#5B8CFF', '#F5A54A', '#7EE0C3', '#E879A6', '#C9A2FF', '#FFD166', '#4FC3F7', '#FF8A65'];

/** Normalise a score map to 0..1 so it can drive node size and brightness. */
const normalise = (scores) => {
    const vals = Object.values(scores).map(Number).filter(Number.isFinite);
    const min = Math.min(...vals), max = Math.max(...vals);
    const span = max - min || 1;
    return new Map(Object.entries(scores).map(([id, s]) => [id, (Number(s) - min) / span]));
};

/**
 * How a result is drawn: a highlighted path, a visit order, community colours or scores.
 * graph is { directed, weights } (weights: a WeightIndex).
 */
export const buildView = (algo, data, { directed, weights }) => {
    if (algo === 'dijkstra' || algo === 'astar') {
        const ids = data?.pathNodeIds || [];
        // Path edge -> the weight of the step the path actually takes
        const pathEdges = new Map();
        for (let i = 0; i < ids.length - 1; i++) {
            pathEdges.set(lineKey(ids[i], ids[i + 1], directed), weights.lookup(ids[i], ids[i + 1], directed));
        }
        return { kind: 'path', ids: new Set(ids), edges: pathEdges, first: ids[0], last: ids[ids.length - 1] };
    }
    if (algo === 'bfs' || algo === 'dfs') {
        const order = Array.isArray(data) ? data : [];
        return { kind: 'traversal', order: new Map(order.map((id, i) => [id, i])) };
    }
    if (algo === 'louvain') {
        const ids = [...new Set(Object.values(data || {}))];
        const colorFor = new Map(ids.map((cid, i) => [cid, COMMUNITY_COLORS[i % COMMUNITY_COLORS.length]]));
        return { kind: 'community', colorOf: new Map(Object.entries(data || {}).map(([n, cid]) => [n, colorFor.get(cid)])) };
    }
    return { kind: 'score', scores: normalise(data || {}) };
};

/** Extra details for the results panel that only the canvas knows (edge weights, colours). */
export const describeResult = (data, view, { directed, weights }) => {
    if (view.kind === 'path') {
        const ids = data?.pathNodeIds || [];
        return { steps: ids.map((id, i) => ({ id, weight: i === 0 ? null : weights.lookup(ids[i - 1], id, directed) })) };
    }
    if (view.kind === 'community') {
        const groups = new Map();
        for (const [nodeId, cid] of Object.entries(data || {})) {
            if (!groups.has(cid)) groups.set(cid, { id: cid, color: view.colorOf.get(nodeId), members: [] });
            groups.get(cid).members.push(nodeId);
        }
        return { communities: [...groups.values()].sort((a, b) => b.members.length - a.members.length) };
    }
    return {};
};
