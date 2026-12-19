import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import axios from 'axios';
import GraphCanvas from '../components/GraphCanvas.vue';

vi.mock('axios', () => ({
    default: {
        post: vi.fn(),
        get: vi.fn(),
        delete: vi.fn(),
    }
}));

// Backend shapes: nodes carry a properties map; edges nest source/target nodes
let serverNodes;
const serverEdges = [{ source: { id: 'A' }, target: { id: 'B' }, weight: 2 }];

const nodeSyncCalls = () => axios.post.mock.calls.filter(([url]) => url.endsWith('/nodes'));

describe('GraphCanvas', () => {
    beforeEach(() => {
        serverNodes = [{ id: 'A', properties: {} }, { id: 'B', properties: {} }];
        axios.post.mockReset();
        axios.get.mockReset();
        axios.delete.mockReset();
        axios.delete.mockResolvedValue({});
        axios.post.mockImplementation(async (url) =>
            url.includes('/seed/random') || url.endsWith('/load') ? { data: { id: 'g1' } } : { data: {} });
        axios.get.mockImplementation(async (url) =>
            ({ data: url.endsWith('/nodes') ? serverNodes : serverEdges }));

        // jsdom has no canvas or animation frames
        vi.stubGlobal('requestAnimationFrame', vi.fn());
        vi.stubGlobal('cancelAnimationFrame', vi.fn());
        vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        vi.restoreAllMocks();
    });

    it('sends laid-out node positions to the backend after seeding', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();

        const calls = nodeSyncCalls();
        expect(calls).toHaveLength(1);
        expect(calls[0][0]).toContain('/g1/nodes');
        const payload = calls[0][1];
        expect(payload.map(n => n.id)).toEqual(['A', 'B']);
        for (const n of payload) {
            expect(Number.isFinite(n.properties.x)).toBe(true);
            expect(Number.isFinite(n.properties.y)).toBe(true);
        }
        wrapper.unmount();
    });

    it('reads edges from nested source/target ids', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();

        const [, meta] = wrapper.emitted('graph-updated').at(-1);
        expect(meta.edgeCount).toBe(1);
        wrapper.unmount();
    });

    it('keeps saved positions when loading a graph and does not re-sync them', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        axios.post.mockClear();

        serverNodes = [
            { id: 'A', properties: { x: 10, y: 20, label: 'N7' } },
            { id: 'b1c2d3e4-uuid', properties: { x: 30, y: 40 } }
        ];
        await wrapper.vm.loadGraphId('g2');
        await flushPromises();

        const [nodes] = wrapper.emitted('graph-updated').at(-1);
        expect(nodes.map(n => [n.label, n.x, n.y])).toEqual([['N7', 10, 20], ['b1c2', 30, 40]]);
        expect(nodeSyncCalls()).toHaveLength(0);
        wrapper.unmount();
    });

    it('takes the direction of a loaded graph from the backend', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        expect(wrapper.emitted('graph-updated').at(-1)[1].directed).toBe(false);

        await wrapper.vm.loadGraphId('g2', true);
        await flushPromises();
        expect(wrapper.emitted('graph-updated').at(-1)[1].directed).toBe(true);
        wrapper.unmount();
    });

    it('draws an edge only after the backend accepts it', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        serverNodes = [
            { id: 'A', properties: { x: 100, y: 100 } },
            { id: 'C', properties: { x: 400, y: 100 } }
        ];
        await wrapper.vm.loadGraphId('g2');
        await flushPromises();
        const before = wrapper.emitted('graph-updated').length;

        axios.post.mockRejectedValue({ response: { data: 'Graph not found: g2' } });
        const canvas = wrapper.find('canvas');
        canvas.element.getBoundingClientRect = () => ({ left: 0, top: 0, width: 800, height: 600 });
        // jsdom has no size, so the camera stays at zoom 1 with no offset: screen = world
        const click = async (x, y) => {
            await canvas.trigger('mousedown', { button: 0, clientX: x, clientY: y });
            await canvas.trigger('mouseup', { button: 0, clientX: x, clientY: y });
        };
        await click(100, 100);
        await click(400, 100);
        await flushPromises();

        expect(axios.post.mock.calls.some(([url]) => url.endsWith('/g2/edges'))).toBe(true);
        const updates = wrapper.emitted('graph-updated').slice(before);
        expect(updates.every(([, meta]) => meta.edgeCount === 1)).toBe(true); // only the A-B edge from the server
        expect(wrapper.emitted('edit-failed').at(-1)[0]).toContain('Graph not found');

        // Once the backend accepts it, the edge is drawn
        axios.post.mockResolvedValue({ data: {} });
        await click(100, 100);
        await click(400, 100);
        await flushPromises();
        expect(wrapper.emitted('graph-updated').at(-1)[1].edgeCount).toBe(2);
        wrapper.unmount();
    });

    it('drops an algorithm result that arrives after the view was cleared', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();

        let respond;
        axios.post.mockImplementation((url) => url.includes('closeness')
            ? new Promise(resolve => { respond = resolve; })
            : Promise.resolve({ data: {} }));
        const run = wrapper.vm.runAlgorithm('closeness');
        await flushPromises();

        wrapper.vm.clearResult(); // e.g. the user picked another algorithm meanwhile
        respond({ data: { result: { A: 1, B: 0.5 }, executionTimeMs: 5 } });
        await run;
        await flushPromises();

        expect(wrapper.emitted('algorithm-complete')).toBeUndefined();
        expect(wrapper.emitted('loading').at(-1)).toEqual([false]);
        wrapper.unmount();
    });

    it('keeps its graph when the page only goes into the back/forward cache', async () => {
        const fetchSpy = vi.fn(() => Promise.resolve());
        vi.stubGlobal('fetch', fetchSpy);
        const wrapper = mount(GraphCanvas);
        await flushPromises();

        window.dispatchEvent(Object.assign(new Event('pagehide'), { persisted: true }));
        expect(fetchSpy).not.toHaveBeenCalled();

        window.dispatchEvent(Object.assign(new Event('pagehide'), { persisted: false }));
        expect(fetchSpy).toHaveBeenCalledWith(expect.stringContaining('/g1'), expect.objectContaining({ method: 'DELETE' }));
        wrapper.unmount();
    });

    it('keeps both directions of a directed pair and highlights only the one a path takes', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        axios.post.mockClear();

        const directedEdges = [
            { source: { id: 'A' }, target: { id: 'B' }, weight: 4 },
            { source: { id: 'B' }, target: { id: 'A' }, weight: 1 },
        ];
        axios.get.mockImplementation(async (url) => ({ data: url.endsWith('/nodes') ? serverNodes : directedEdges }));
        await wrapper.vm.seedRandomGraph(true);
        await flushPromises();
        expect(axios.post.mock.calls[0][0]).toContain('directed=true');
        const [, meta] = wrapper.emitted('graph-updated').at(-1);
        expect(meta).toMatchObject({ edgeCount: 2, directed: true });

        // A->B costs 4 even though B->A costs 1: direction matters
        axios.post.mockImplementation(async (url) => url.includes('dijkstra')
            ? { data: { result: { pathNodeIds: ['A', 'B'], totalCost: 4 }, executionTimeMs: 0 } }
            : { data: {} });
        await wrapper.vm.runAlgorithm('dijkstra', 'A', 'B');
        await flushPromises();
        expect(wrapper.emitted('algorithm-complete').at(-1)[0].steps.map(s => s.weight)).toEqual([null, 4]);
        wrapper.unmount();
    });

    it('places nodes without edges in a row just below the rest of the graph', async () => {
        // A-B-C connected, D and E isolated; no saved positions, so the canvas lays them out
        serverNodes = ['A', 'B', 'C', 'D', 'E'].map(id => ({ id, properties: {} }));
        const chain = [
            { source: { id: 'A' }, target: { id: 'B' }, weight: 1 },
            { source: { id: 'B' }, target: { id: 'C' }, weight: 1 },
        ];
        axios.get.mockImplementation(async (url) => ({ data: url.endsWith('/nodes') ? serverNodes : chain }));
        const wrapper = mount(GraphCanvas);
        await flushPromises();

        const [nodes] = wrapper.emitted('graph-updated').at(-1);
        const at = Object.fromEntries(nodes.map(n => [n.id, n]));
        const connected = ['A', 'B', 'C'].map(id => at[id]);
        const bottom = Math.max(...connected.map(n => n.y));
        const left = Math.min(...connected.map(n => n.x));
        const right = Math.max(...connected.map(n => n.x));

        for (const id of ['D', 'E']) {
            expect(at[id].y).toBeGreaterThan(bottom);        // below the graph...
            expect(at[id].y - bottom).toBeLessThan(250);    // ...but right next to it, not flung away
            expect(at[id].x).toBeGreaterThanOrEqual(left - 1);
            expect(at[id].x).toBeLessThanOrEqual(Math.max(right, left + 250));
        }
        expect(at.D.y).toBe(at.E.y);                         // one row
        expect(Math.abs(at.D.x - at.E.x)).toBeGreaterThanOrEqual(40); // not overlapping
        wrapper.unmount();
    });

    it('creates a node on the backend when the canvas is clicked', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        axios.post.mockClear();

        const canvas = wrapper.find('canvas');
        canvas.element.getBoundingClientRect = () => ({ left: 0, top: 0, width: 800, height: 600 });
        await canvas.trigger('mouseup', { button: 0, clientX: 5, clientY: 5 });
        await flushPromises();

        const calls = nodeSyncCalls();
        expect(calls).toHaveLength(1);
        expect(calls[0][1]).toHaveLength(1);
        expect(calls[0][1][0].properties).toEqual({ x: expect.any(Number), y: expect.any(Number), label: 'N0' });
        wrapper.unmount();
    });

    it('uses the lightest of parallel edges for path step weights', async () => {
        // Two A-B edges plus B-C, each listed once as the backend lists undirected edges
        const parallel = [
            { source: { id: 'A' }, target: { id: 'B' }, weight: 5 },
            { source: { id: 'A' }, target: { id: 'B' }, weight: 1 },
            { source: { id: 'B' }, target: { id: 'C' }, weight: 2 },
        ];
        serverNodes = [{ id: 'A', properties: {} }, { id: 'B', properties: {} }, { id: 'C', properties: {} }];
        axios.get.mockImplementation(async (url) => ({ data: url.endsWith('/nodes') ? serverNodes : parallel }));
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        expect(wrapper.emitted('graph-updated').at(-1)[1].edgeCount).toBe(2); // one line per pair

        axios.post.mockImplementation(async (url) => url.includes('dijkstra')
            ? { data: { result: { pathNodeIds: ['C', 'B', 'A'], totalCost: 3 }, executionTimeMs: 0 } }
            : { data: {} });
        await wrapper.vm.runAlgorithm('dijkstra', 'C', 'A');
        await flushPromises();

        const done = wrapper.emitted('algorithm-complete').at(-1)[0];
        expect(done.steps.map(s => s.weight)).toEqual([null, 2, 1]); // C->B->A, against the listed direction
        wrapper.unmount();
    });

    it('deletes the previous graph on the backend when switching graphs', async () => {
        const wrapper = mount(GraphCanvas);
        await flushPromises();
        expect(axios.delete).not.toHaveBeenCalled();

        await wrapper.vm.loadGraphId('g2');
        await flushPromises();

        expect(axios.delete).toHaveBeenCalledTimes(1);
        expect(axios.delete.mock.calls[0][0]).toMatch(/\/g1$/);
        wrapper.unmount();
    });

    it('releases the current graph when the page is closed', async () => {
        const fetchMock = vi.fn().mockResolvedValue({});
        vi.stubGlobal('fetch', fetchMock);
        const wrapper = mount(GraphCanvas);
        await flushPromises();

        window.dispatchEvent(new Event('pagehide'));

        expect(fetchMock).toHaveBeenCalledWith(expect.stringMatching(/\/g1$/), { method: 'DELETE', keepalive: true });
        wrapper.unmount();
    });
});
