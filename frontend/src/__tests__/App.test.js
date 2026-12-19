import { describe, it, expect, vi, beforeEach } from 'vitest';
import { mount } from '@vue/test-utils';
import App from '../App.vue';

// Mock axios
vi.mock('axios', () => ({
    default: {
        post: vi.fn(),
        get: vi.fn(),
    }
}));

// Mock GraphCanvas since it relies on canvas APIs
const runAlgorithm = vi.fn();
const seedRandomGraph = vi.fn();
const clearResult = vi.fn();
const GraphCanvasStub = {
    template: '<div class="graph-canvas-stub"></div>',
    methods: {
        runAlgorithm,
        clearResult,
        clearGraph: vi.fn(),
        seedRandomGraph,
        loadGraphId: vi.fn(),
        resetView: vi.fn(),
    },
    setup() {
        return { graphId: 'test-graph-id' };
    }
};

const labels = (wrapper) => wrapper.findAll('label').map(l => l.text());
const clickTab = async (wrapper, name) => {
    const tab = wrapper.findAll('[role="tab"]').find(t => t.text() === name);
    await tab.trigger('click');
};

describe('App.vue', () => {
    let wrapper;

    beforeEach(() => {
        runAlgorithm.mockClear();
        seedRandomGraph.mockClear();
        clearResult.mockClear();
        wrapper = mount(App, {
            global: {
                stubs: {
                    GraphCanvas: GraphCanvasStub
                }
            }
        });
    });

    it('renders the header', () => {
        expect(wrapper.find('h1').text()).toBe('Graph Analytics');
    });

    it('renders all algorithm tabs', () => {
        const tabs = wrapper.findAll('[role="tab"]').map(t => t.text());
        expect(tabs).toEqual(['Shortest path', 'Traversal', 'PageRank', 'Communities', 'Centrality']);
    });

    it('shows graph stats from the canvas', async () => {
        wrapper.vm.onGraphUpdated([{ id: 'A', label: 'A' }, { id: 'B', label: 'B' }], { edgeCount: 1, directed: false });
        await wrapper.vm.$nextTick();
        expect(wrapper.find('.stats').text()).toBe('2 nodes · 1 edge · undirected');
    });

    it('shows source and target selectors for shortest path', () => {
        expect(labels(wrapper)).toEqual(expect.arrayContaining(['Source node', 'Target node']));
    });

    it('hides target selector for traversal', async () => {
        await clickTab(wrapper, 'Traversal');
        expect(labels(wrapper).some(l => l.startsWith('Source node'))).toBe(true);
        expect(labels(wrapper).some(l => l.startsWith('Target node'))).toBe(false);
    });

    it('shows PageRank parameters and no node selectors', async () => {
        await clickTab(wrapper, 'PageRank');
        const text = labels(wrapper).join(' ');
        expect(text).toContain('Damping factor');
        expect(text).toContain('Max iterations');
        expect(text).not.toContain('Source node');
    });

    it('switches algorithm variant and clears the old result', async () => {
        const astar = wrapper.findAll('[role="radio"]').find(b => b.text() === 'A*');
        await astar.trigger('click');
        expect(wrapper.vm.currentAlgo).toBe('astar');
        expect(clearResult).toHaveBeenCalled();
    });

    it('runs the selected algorithm with its parameters', async () => {
        await clickTab(wrapper, 'PageRank');
        await wrapper.find('.run-btn').trigger('click');
        expect(runAlgorithm).toHaveBeenCalledWith('pagerank', '', '', expect.objectContaining({ dampingFactor: 0.85, maxIterations: 100 }));
    });

    it('drops a source/target that no longer exists after the graph changes', async () => {
        wrapper.vm.onGraphUpdated([{ id: 'A', label: 'A' }, { id: 'B', label: 'B' }], {});
        expect(wrapper.vm.sourceNodeId).toBe('A');
        expect(wrapper.vm.targetNodeId).toBe('B');

        wrapper.vm.onGraphUpdated([{ id: 'X', label: 'X' }, { id: 'Y', label: 'Y' }], {});
        expect(wrapper.vm.sourceNodeId).toBe('X');
        expect(wrapper.vm.targetNodeId).toBe('Y');
    });

    it('shows empty results state by default', () => {
        expect(wrapper.find('.empty-state').exists()).toBe(true);
        expect(wrapper.find('.empty-state').text()).toContain('press Run');
    });

    it('shows a loading bar and disables Run while loading', async () => {
        expect(wrapper.find('.loading-bar').exists()).toBe(false);

        wrapper.vm.isLoading = true;
        await wrapper.vm.$nextTick();

        expect(wrapper.find('.loading-bar').exists()).toBe(true);
        const runBtn = wrapper.find('.run-btn');
        expect(runBtn.attributes('disabled')).toBeDefined();
        expect(runBtn.text()).toContain('Running');
    });

    it('shows error state when algoError is set', async () => {
        wrapper.vm.algoError = 'Test error message';
        await wrapper.vm.$nextTick();

        expect(wrapper.find('.error-state').exists()).toBe(true);
        expect(wrapper.find('.error-state').text()).toContain('Test error message');
    });

    it('shows modal when openModal is called', async () => {
        expect(wrapper.find('.modal-overlay').exists()).toBe(false);

        wrapper.vm.openModal('Test Title', 'test placeholder', 'default');
        await wrapper.vm.$nextTick();

        expect(wrapper.find('.modal-overlay').exists()).toBe(true);
        expect(wrapper.find('.modal h3').text()).toBe('Test Title');
    });

    it('closes modal on cancel', async () => {
        const promise = wrapper.vm.openModal('Test', 'placeholder');
        await wrapper.vm.$nextTick();

        wrapper.vm.cancelModal();
        await wrapper.vm.$nextTick();

        expect(await promise).toBeNull();
        expect(wrapper.find('.modal-overlay').exists()).toBe(false);
    });

    it('returns input on confirm', async () => {
        const promise = wrapper.vm.openModal('Test', 'placeholder', 'myvalue');
        await wrapper.vm.$nextTick();

        wrapper.vm.confirmModal();
        await wrapper.vm.$nextTick();

        expect(await promise).toBe('myvalue');
    });

    it('shows path cost, hops and route for a shortest path result', async () => {
        wrapper.vm.onAlgorithmComplete({
            algo: 'dijkstra',
            time: 42,
            result: { pathNodeIds: ['A', 'B', 'C'], totalCost: 3.5 },
            steps: [{ id: 'A', weight: null }, { id: 'B', weight: 1.5 }, { id: 'C', weight: 2 }]
        });
        await wrapper.vm.$nextTick();

        expect(wrapper.vm.lastDistance).toBe(3.5);
        const tiles = wrapper.findAll('.tile-value').map(t => t.text());
        expect(tiles).toEqual(['3.50', '2']);
        expect(wrapper.findAll('.route li')).toHaveLength(3);
        expect(wrapper.find('.route').text()).toContain('+2.0 = 3.5');
        expect(wrapper.find('.results-head').text()).toContain('42 ms');
    });

    it('shows Unreachable instead of crashing when no path exists', async () => {
        // Backend serializes +Infinity as the string "Infinity"
        wrapper.vm.onAlgorithmComplete({
            algo: 'dijkstra',
            time: 5,
            result: { pathNodeIds: [], totalCost: 'Infinity' }
        });
        await wrapper.vm.$nextTick();

        expect(wrapper.vm.lastDistance).toBe(Infinity);
        expect(wrapper.text()).toContain('Unreachable');
        expect(wrapper.find('.no-path').exists()).toBe(true);
    });

    it('lists communities with their members', async () => {
        wrapper.vm.onAlgorithmComplete({
            algo: 'louvain',
            time: 4,
            result: { A: 'c1', B: 'c1', C: 'c2' },
            communities: [{ id: 'c1', color: '#5B8CFF', members: ['A', 'B'] }, { id: 'c2', color: '#F5A54A', members: ['C'] }]
        });
        await wrapper.vm.$nextTick();

        const items = wrapper.findAll('.community');
        expect(items).toHaveLength(2);
        expect(items[0].text()).toContain('2 nodes');
    });

    it('ranks scores in a table, top 10 first', async () => {
        const result = Object.fromEntries(Array.from({ length: 12 }, (_, i) => ['N' + i, i / 100]));
        wrapper.vm.onAlgorithmComplete({ algo: 'pagerank', time: 5, result });
        await wrapper.vm.$nextTick();

        const rows = wrapper.findAll('.rank tbody tr');
        expect(rows).toHaveLength(10);
        expect(rows[0].text()).toContain('N11');

        await wrapper.find('.link-btn').trigger('click');
        expect(wrapper.findAll('.rank tbody tr')).toHaveLength(12);
    });

    it('handles algorithm completion with error', async () => {
        wrapper.vm.onAlgorithmComplete({
            algo: 'dijkstra',
            time: null,
            result: null,
            error: 'Node not found'
        });
        await wrapper.vm.$nextTick();

        expect(wrapper.vm.algoError).toBe('Node not found');
        expect(wrapper.vm.lastExecutionTime).toBeNull();
    });

    it('sorts algorithm results descending', () => {
        wrapper.vm.lastAlgoResult = { A: 0.5, B: 0.8, C: 0.1 };

        const sorted = wrapper.vm.sortedAlgoResult;
        expect(sorted.map(([k]) => k)).toEqual(['B', 'A', 'C']);
    });

    it('switching graph kind seeds a new graph of that kind', async () => {
        const kind = (name) => wrapper.findAll('[role="radio"]').find(b => b.text() === name);
        expect(kind('Undirected').attributes('aria-checked')).toBe('true');

        await kind('Undirected').trigger('click');
        expect(seedRandomGraph).not.toHaveBeenCalled(); // already undirected

        await kind('Directed').trigger('click');
        expect(seedRandomGraph).toHaveBeenCalledWith(true);

        // The canvas reports the new graph; the switch and the stats follow it
        wrapper.findComponent(GraphCanvasStub).vm.$emit('graph-updated', [], { edgeCount: 0, directed: true });
        await wrapper.vm.$nextTick();
        expect(kind('Directed').attributes('aria-checked')).toBe('true');
        expect(wrapper.find('.stats').text()).toContain('directed');
    });
});
