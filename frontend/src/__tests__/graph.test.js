import { describe, it, expect, vi, beforeEach } from 'vitest';
import axios from 'axios';
import { lineKey, toCanvasEdges } from '../graph/edges.js';
import { fitZoom, forceLayout, MIN_ZOOM } from '../graph/layout.js';
import { buildView, describeResult } from '../graph/results.js';
import * as api from '../api/graphApi.js';

vi.mock('axios', () => ({
    default: { post: vi.fn(), get: vi.fn(), delete: vi.fn() },
}));

const edge = (s, t, weight) => ({ source: { id: s }, target: { id: t }, weight });

describe('edges', () => {
    it('merges parallel edges into one line with the lightest weight', () => {
        const { edges, weights } = toCanvasEdges([edge('A', 'B', 3), edge('B', 'A', 1), edge('B', 'C', 2)], false);
        expect(edges).toHaveLength(2);
        expect(edges.find(e => e.source === 'A').weight).toBe(1);
        expect(weights.lookup('A', 'B', false)).toBe(1);
        expect(weights.lookup('C', 'B', false)).toBe(2); // undirected: either direction
    });

    it('keeps both directions apart in a directed graph', () => {
        const { edges, weights } = toCanvasEdges([edge('A', 'B', 3), edge('B', 'A', 1)], true);
        expect(edges).toHaveLength(2);
        expect(weights.lookup('A', 'B', true)).toBe(3);
        expect(weights.lookup('C', 'B', true)).toBeNull();
        expect(lineKey('A', 'B', true)).not.toBe(lineKey('B', 'A', true));
        expect(lineKey('A', 'B', false)).toBe(lineKey('B', 'A', false));
    });
});

describe('layout', () => {
    it('fits bounds with padding and clamps the zoom', () => {
        expect(fitZoom({ minX: 0, maxX: 100, minY: 0, maxY: 100 }, { w: 1000, h: 1000 })).toBe(1.5);
        expect(fitZoom({ minX: 0, maxX: 1e6, minY: 0, maxY: 1e6 }, { w: 1000, h: 1000 })).toBe(MIN_ZOOM);
    });

    it('places every node, isolated ones below the rest', () => {
        const nodes = ['A', 'B', 'C', 'Z'].map(id => ({ id }));
        const placed = forceLayout(nodes, [{ source: 'A', target: 'B' }, { source: 'B', target: 'C' }], { w: 800, h: 600 });
        expect(placed.map(n => n.id)).toEqual(['A', 'B', 'C', 'Z']);
        expect(placed.every(n => Number.isFinite(n.x) && Number.isFinite(n.y))).toBe(true);
        const lowestLinked = Math.max(...placed.slice(0, 3).map(n => n.y));
        expect(placed[3].y).toBeGreaterThan(lowestLinked);
    });
});

describe('results', () => {
    const graph = () => ({ directed: false, weights: toCanvasEdges([edge('A', 'B', 2), edge('B', 'C', 5)], false).weights });

    it('labels each path step with the weight it takes', () => {
        const data = { pathNodeIds: ['A', 'B', 'C'], totalCost: 7 };
        const view = buildView('dijkstra', data, graph());
        expect(view.kind).toBe('path');
        expect(describeResult(data, view, graph()).steps.map(s => s.weight)).toEqual([null, 2, 5]);
    });

    it('groups communities, largest first, one colour each', () => {
        const data = { A: 'x', B: 'y', C: 'y' };
        const view = buildView('louvain', data, graph());
        const { communities } = describeResult(data, view, graph());
        expect(communities.map(c => c.members.length)).toEqual([2, 1]);
        expect(communities[0].color).not.toBe(communities[1].color);
    });

    it('scales scores to 0..1', () => {
        const view = buildView('pagerank', { A: 0.2, B: 0.6, C: 0.4 }, graph());
        const [a, b, c] = view.scores.values();
        expect([a, b]).toEqual([0, 1]);
        expect(c).toBeCloseTo(0.5);
    });
});

describe('graphApi', () => {
    beforeEach(() => {
        axios.post.mockReset().mockResolvedValue({ data: { result: [], executionTimeMs: 1 } });
        axios.get.mockReset();
    });

    it('sends only the parameters each algorithm takes', async () => {
        await api.runAlgorithm('g', 'dijkstra', { source: 'A', target: 'B', weighted: true });
        await api.runAlgorithm('g', 'louvain', { source: 'A', target: 'B' });
        await api.runAlgorithm('g', 'betweenness', { source: 'A' });
        expect(axios.post.mock.calls.map(([url]) => url)).toEqual([
            '/api/graphs/g/algorithms/shortest-path/dijkstra?source=A&target=B',
            '/api/graphs/g/algorithms/community/louvain',
            '/api/graphs/g/algorithms/centrality/betweenness?weighted=false',
        ]);
    });

    it('encodes file names', async () => {
        await api.saveGraph('g', 'my graph.json');
        expect(axios.post.mock.calls[0][0]).toBe('/api/graphs/g/save?filename=my%20graph.json');
    });

    it('fetches pages until a short one comes back', async () => {
        const full = Array.from({ length: 1000 }, (_, i) => ({ id: `N${i}` }));
        axios.get.mockResolvedValueOnce({ data: full }).mockResolvedValueOnce({ data: [{ id: 'last' }] });
        const all = await api.fetchAll('g', 'nodes');
        expect(all).toHaveLength(1001);
        expect(axios.get.mock.calls.map(([, opts]) => opts.params.page)).toEqual([0, 1]);
    });
});
