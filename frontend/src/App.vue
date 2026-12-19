<script setup>
import { ref, computed, watch } from 'vue';
import axios from 'axios';
import GraphCanvas from './components/GraphCanvas.vue';

const graphCanvasRef = ref(null);

// ---------- Algorithm selection ----------

const GROUPS = [
    { id: 'path', label: 'Shortest path' },
    { id: 'traversal', label: 'Traversal' },
    { id: 'pagerank', label: 'PageRank' },
    { id: 'communities', label: 'Communities' },
    { id: 'centrality', label: 'Centrality' },
];

const VARIANTS = {
    path: [['dijkstra', 'Dijkstra'], ['astar', 'A*']],
    traversal: [['bfs', 'BFS'], ['dfs', 'DFS']],
    centrality: [['closeness', 'Closeness'], ['betweenness', 'Betweenness']],
};

const ALGO_NAMES = {
    dijkstra: 'Dijkstra', astar: 'A*', bfs: 'BFS', dfs: 'DFS', pagerank: 'PageRank',
    louvain: 'Louvain', closeness: 'Closeness', betweenness: 'Betweenness',
};

const group = ref('path');
const variant = ref({ path: 'dijkstra', traversal: 'bfs', centrality: 'closeness' });

const currentAlgo = computed(() => {
    if (group.value === 'pagerank') return 'pagerank';
    if (group.value === 'communities') return 'louvain';
    return variant.value[group.value];
});

const needsSource = computed(() => ['path', 'traversal'].includes(group.value));
const needsTarget = computed(() => group.value === 'path');

// Parameters the backend accepts
const dampingFactor = ref(0.85);
const maxIterations = ref(100);
const weighted = ref(false);

// ---------- Graph state (reported by the canvas) ----------

const availableNodes = ref([]);
const edgeCount = ref(0);
const isDirected = ref(false);
const sourceNodeId = ref('');
const targetNodeId = ref('');

const graphStats = computed(() =>
    `${availableNodes.value.length} ${availableNodes.value.length === 1 ? 'node' : 'nodes'} · ${edgeCount.value} ${edgeCount.value === 1 ? 'edge' : 'edges'} · ${isDirected.value ? 'directed' : 'undirected'}`);

const labelOf = (id) => availableNodes.value.find(n => n.id === id)?.label || String(id).substring(0, 6);

// ---------- Results ----------

const lastExecutionTime = ref(null);
const lastAlgo = ref(null);
const lastAlgoResult = ref(null);
const lastDistance = ref(null);
const lastSteps = ref([]);
const lastCommunities = ref([]);
const algoError = ref(null);
const showAllScores = ref(false);

// ---------- Loading & modal ----------

const isLoading = ref(false);
const showModal = ref(false);
const modalTitle = ref('');
const modalPlaceholder = ref('');
const modalInput = ref('');
const modalResolve = ref(null);

// Open a modal and return a promise with the user's input
const openModal = (title, placeholder, defaultVal = '') => {
    return new Promise((resolve) => {
        modalTitle.value = title;
        modalPlaceholder.value = placeholder;
        modalInput.value = defaultVal;
        modalResolve.value = resolve;
        showModal.value = true;
    });
};

const confirmModal = () => {
    showModal.value = false;
    if (modalResolve.value) modalResolve.value(modalInput.value.trim());
    modalResolve.value = null;
};

const cancelModal = () => {
    showModal.value = false;
    if (modalResolve.value) modalResolve.value(null);
    modalResolve.value = null;
};

// ---------- Actions ----------

const resetResults = () => {
    lastExecutionTime.value = null;
    lastAlgo.value = null;
    lastAlgoResult.value = null;
    lastDistance.value = null;
    lastSteps.value = [];
    lastCommunities.value = [];
    algoError.value = null;
    showAllScores.value = false;
};

// A result drawn for one algorithm makes no sense once another is picked
watch(currentAlgo, () => {
    resetResults();
    graphCanvasRef.value?.clearResult?.();
});

const handleRun = () => {
    graphCanvasRef.value?.runAlgorithm(currentAlgo.value, sourceNodeId.value, targetNodeId.value, {
        dampingFactor: dampingFactor.value,
        maxIterations: maxIterations.value,
        weighted: weighted.value,
    });
};

const handleClear = () => {
    graphCanvasRef.value?.clearGraph();
    resetResults();
};

const handleSeed = () => {
    graphCanvasRef.value?.seedRandomGraph(isDirected.value);
    resetResults();
};

// Switching kind starts a new random graph of that kind, like the Seed button does
const setDirected = (directed) => {
    if (directed === isDirected.value) return;
    graphCanvasRef.value?.seedRandomGraph(directed);
    resetResults();
};

// Emitted from GraphCanvas when its nodes or edges change
const onGraphUpdated = (nodes, meta = {}) => {
    availableNodes.value = nodes;
    edgeCount.value = meta.edgeCount ?? edgeCount.value;
    isDirected.value = meta.directed ?? isDirected.value;

    // Drop a selection that no longer exists (e.g. after loading another graph)
    const ids = new Set(nodes.map(n => n.id));
    if (!ids.has(sourceNodeId.value)) sourceNodeId.value = nodes[0]?.id ?? '';
    if (!ids.has(targetNodeId.value)) targetNodeId.value = nodes[Math.min(1, nodes.length - 1)]?.id ?? '';
};

const onAlgorithmComplete = (payload) => {
    resetResults();
    if (payload.error) {
        algoError.value = payload.error;
        return;
    }
    lastAlgo.value = payload.algo;
    lastExecutionTime.value = payload.time;
    lastAlgoResult.value = payload.result;
    lastSteps.value = payload.steps || [];
    lastCommunities.value = payload.communities || [];

    if (payload.algo === 'dijkstra' || payload.algo === 'astar') {
        // Jackson sends an unreachable target's cost (+Infinity) as the string "Infinity",
        // so coerce it and treat anything non-finite as "no path".
        const cost = payload.result?.totalCost;
        if (cost !== undefined && cost !== null) {
            const n = Number(cost);
            lastDistance.value = Number.isFinite(n) ? n : Infinity;
        }
    }
};

const onLoading = (loading) => {
    isLoading.value = loading;
};

const resultKind = computed(() => {
    const a = lastAlgo.value;
    if (a === 'dijkstra' || a === 'astar') return 'path';
    if (a === 'bfs' || a === 'dfs') return 'traversal';
    if (a === 'louvain') return 'communities';
    if (a) return 'scores';
    return null;
});

const sortedAlgoResult = computed(() => {
    if (!lastAlgoResult.value) return [];
    return Object.entries(lastAlgoResult.value).sort((a, b) => {
        const valA = parseFloat(a[1]);
        const valB = parseFloat(b[1]);
        if (valA > valB) return -1;
        if (valA < valB) return 1;
        return 0;
    });
});

const visibleScores = computed(() => showAllScores.value ? sortedAlgoResult.value : sortedAlgoResult.value.slice(0, 10));

const formatScore = (v) => {
    const n = Number(v);
    if (!Number.isFinite(n)) return String(v);
    return Math.abs(n) >= 100 ? n.toFixed(1) : n.toFixed(4);
};

// Running total for each step of the path
const routeRows = computed(() => {
    let total = 0;
    return lastSteps.value.map((s, i) => {
        if (i === 0 || s.weight == null) return { id: s.id, detail: i === 0 ? 'start' : '' };
        total += s.weight;
        return { id: s.id, detail: `+${s.weight.toFixed(1)} = ${total.toFixed(1)}` };
    });
});

// ---------- Persistence ----------

const apiBase = import.meta.env.VITE_API_BASE || '/api/graphs'; // same origin: Vite proxies it in dev, Spring serves the page in Docker

const handleSave = async () => {
    if (!graphCanvasRef.value?.graphId) return;

    const title = await openModal('Save graph', 'File name, e.g. network1', 'network1');
    if (!title) return;

    isLoading.value = true;
    try {
        const filename = encodeURIComponent(title + '.json');
        await axios.post(`${apiBase}/${graphCanvasRef.value.graphId}/save?filename=${filename}`);
        algoError.value = null;
    } catch (e) {
        algoError.value = 'Failed to save: ' + (e.response?.data || 'Unknown error');
    } finally {
        isLoading.value = false;
    }
};

const handleLoad = async () => {
    if (!graphCanvasRef.value) return;

    const title = await openModal('Load graph', 'File name to load, e.g. network1', 'network1');
    if (!title) return;

    isLoading.value = true;
    try {
        const filename = encodeURIComponent(title + '.json');
        const res = await axios.post(`${apiBase}/load?filename=${filename}`);
        graphCanvasRef.value.loadGraphId(res.data.id, res.data.directed === true);
        resetResults();
    } catch (e) {
        algoError.value = 'Failed to load: ' + (e.response?.data || 'File not found');
    } finally {
        isLoading.value = false;
    }
};
</script>

<template>
  <div class="app">
    <!-- Modal -->
    <Transition name="fade">
      <div v-if="showModal" class="modal-overlay" @click.self="cancelModal">
        <div class="modal panel" role="dialog" aria-modal="true" :aria-label="modalTitle">
          <h3>{{ modalTitle }}</h3>
          <input
            v-model="modalInput"
            :placeholder="modalPlaceholder"
            :aria-label="modalTitle"
            class="field"
            @keyup.enter="confirmModal"
            @keyup.esc="cancelModal"
            autofocus
          />
          <div class="modal-actions">
            <button class="btn" @click="cancelModal">Cancel</button>
            <button class="btn btn-primary" @click="confirmModal" :disabled="!modalInput.trim()">Confirm</button>
          </div>
        </div>
      </div>
    </Transition>

    <!-- Top bar -->
    <header class="topbar panel">
      <div class="brand">
        <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="#5B8CFF" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="5" cy="6" r="2.5"/><circle cx="19" cy="6" r="2.5"/><circle cx="12" cy="18" r="2.5"/><path d="M7.3 7.2 10.6 16M16.7 7.2 13.4 16M7.5 6h9"/></svg>
        <h1>Graph Analytics</h1>
        <p class="stats">{{ graphStats }}</p>
      </div>

      <div class="tabs" role="tablist" aria-label="Algorithm">
        <button
          v-for="g in GROUPS"
          :key="g.id"
          role="tab"
          :aria-selected="group === g.id"
          :class="['tab', { active: group === g.id }]"
          @click="group = g.id"
        >{{ g.label }}</button>
      </div>

      <div class="toolbar">
        <div class="segmented kind" role="radiogroup" aria-label="Graph kind">
          <button
            v-for="[directed, label] in [[false, 'Undirected'], [true, 'Directed']]"
            :key="label"
            role="radio"
            :aria-checked="isDirected === directed"
            :class="['seg', { active: isDirected === directed }]"
            :title="isDirected === directed ? `This graph is ${label.toLowerCase()}` : `New random ${label.toLowerCase()} graph`"
            :disabled="isLoading"
            @click="setDirected(directed)"
          >{{ label }}</button>
        </div>
        <span class="divider" aria-hidden="true"></span>
        <button class="icon-btn" aria-label="Generate random graph" title="Generate random graph" :disabled="isLoading" @click="handleSeed">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5"/></svg>
        </button>
        <button class="icon-btn" aria-label="Save graph" title="Save graph" :disabled="isLoading" @click="handleSave">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3v12M7 10l5 5 5-5M5 21h14"/></svg>
        </button>
        <button class="icon-btn" aria-label="Load graph" title="Load graph" :disabled="isLoading" @click="handleLoad">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 15V3M7 8l5-5 5 5M5 21h14"/></svg>
        </button>
        <button class="icon-btn danger" aria-label="Clear canvas" title="Clear canvas" :disabled="isLoading" @click="handleClear">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/></svg>
        </button>
        <span class="divider" aria-hidden="true"></span>
        <span class="credit">Made by <strong>Mehdi Lakhouane</strong></span>
        <span class="divider" aria-hidden="true"></span>
        <button class="btn btn-primary run-btn" :disabled="isLoading" @click="handleRun">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M7 4v16l13-8z"/></svg>
          {{ isLoading ? 'Running…' : 'Run' }}
        </button>
      </div>
    </header>

    <div class="workspace">
      <!-- Parameters -->
      <aside class="panel side params" aria-label="Parameters">
        <h2 class="eyebrow">Parameters</h2>

        <div v-if="VARIANTS[group]" class="segmented" role="radiogroup" :aria-label="`${GROUPS.find(g => g.id === group).label} algorithm`">
          <button
            v-for="[id, label] in VARIANTS[group]"
            :key="id"
            role="radio"
            :aria-checked="variant[group] === id"
            :class="['seg', { active: variant[group] === id }]"
            @click="variant[group] = id"
          >{{ label }}</button>
        </div>

        <label v-if="needsSource" class="control">
          <span>Source node</span>
          <select v-model="sourceNodeId" class="field">
            <option v-for="n in availableNodes" :key="n.id" :value="n.id">{{ n.label }}</option>
          </select>
        </label>

        <label v-if="needsTarget" class="control">
          <span>Target node</span>
          <select v-model="targetNodeId" class="field">
            <option v-for="n in availableNodes" :key="n.id" :value="n.id">{{ n.label }}</option>
          </select>
        </label>

        <template v-if="group === 'pagerank'">
          <label class="control">
            <span class="control-row">Damping factor <span class="mono">{{ Number(dampingFactor).toFixed(2) }}</span></span>
            <input v-model.number="dampingFactor" type="range" min="0" max="1" step="0.05" />
          </label>
          <label class="control">
            <span>Max iterations</span>
            <input v-model.number="maxIterations" type="number" min="1" max="10000" class="field" />
          </label>
        </template>

        <label v-if="currentAlgo === 'betweenness'" class="check">
          <input v-model="weighted" type="checkbox" />
          <span>Use edge weights</span>
        </label>

        <p class="note">
          <template v-if="group === 'path'">The path and its edge weights are highlighted on the graph.</template>
          <template v-else-if="group === 'traversal'">Visited nodes light up; earlier visits are brighter.</template>
          <template v-else-if="group === 'communities'">Each colour on the graph is one community.</template>
          <template v-else>Node size and brightness show each node's score.</template>
        </p>
      </aside>

      <!-- Graph canvas -->
      <main class="canvas-area">
        <div v-if="isLoading" class="loading-bar" role="progressbar" aria-label="Working"></div>
        <GraphCanvas
          ref="graphCanvasRef"
          :source-id="sourceNodeId"
          :target-id="targetNodeId"
          :show-source="needsSource"
          :show-target="needsTarget"
          @graph-updated="onGraphUpdated"
          @algorithm-complete="onAlgorithmComplete"
          @loading="onLoading"
          @edit-failed="message => (algoError = message)"
        />
      </main>

      <!-- Results -->
      <aside class="panel side results" aria-label="Results" aria-live="polite">
        <div class="results-head">
          <h2 class="eyebrow">Results</h2>
          <span v-if="lastExecutionTime !== null" class="mono muted">{{ ALGO_NAMES[lastAlgo] }} · {{ lastExecutionTime }} ms</span>
        </div>

        <div v-if="algoError" class="error-state">{{ algoError }}</div>

        <p v-else-if="lastExecutionTime === null" class="empty-state">Pick an algorithm and press Run to see results here.</p>

        <!-- Shortest path -->
        <template v-else-if="resultKind === 'path'">
          <div class="tiles">
            <div class="tile">
              <p class="tile-label">Total cost</p>
              <p :class="['tile-value', 'accent-path', { 'tile-text': !Number.isFinite(lastDistance) }]">{{ Number.isFinite(lastDistance) ? lastDistance.toFixed(2) : 'Unreachable' }}</p>
            </div>
            <div class="tile">
              <p class="tile-label">Hops</p>
              <p class="tile-value">{{ Math.max(0, (lastAlgoResult?.pathNodeIds?.length || 0) - 1) }}</p>
            </div>
          </div>
          <p v-if="!lastAlgoResult?.pathNodeIds?.length" class="no-path">No path exists between the selected nodes.</p>
          <ol v-else class="route">
            <li v-for="(row, idx) in routeRows" :key="idx">
              <span class="dot" aria-hidden="true"></span>
              <span class="route-node">{{ labelOf(row.id) }}</span>
              <span class="mono muted">{{ row.detail }}</span>
            </li>
          </ol>
        </template>

        <!-- Traversal -->
        <template v-else-if="resultKind === 'traversal'">
          <div class="tiles">
            <div class="tile">
              <p class="tile-label">Visited</p>
              <p class="tile-value">{{ lastAlgoResult.length }}</p>
            </div>
            <div class="tile">
              <p class="tile-label">Unreached</p>
              <p class="tile-value">{{ Math.max(0, availableNodes.length - lastAlgoResult.length) }}</p>
            </div>
          </div>
          <h3 class="sub">Visit order</h3>
          <ol class="chips">
            <li v-for="(id, idx) in lastAlgoResult.slice(0, 40)" :key="idx" class="chip">
              <span class="muted">{{ idx + 1 }}</span> {{ labelOf(id) }}
            </li>
            <li v-if="lastAlgoResult.length > 40" class="chip muted">+{{ lastAlgoResult.length - 40 }} more</li>
          </ol>
        </template>

        <!-- Communities -->
        <ul v-else-if="resultKind === 'communities'" class="communities">
          <li v-for="(c, idx) in lastCommunities" :key="c.id" class="tile community">
            <div class="community-head">
              <span class="swatch" :style="{ background: c.color }" aria-hidden="true"></span>
              <span class="community-name">Community {{ idx + 1 }}</span>
              <span class="mono muted">{{ c.members.length }} {{ c.members.length === 1 ? 'node' : 'nodes' }}</span>
            </div>
            <p class="members">{{ c.members.map(labelOf).join('  ') }}</p>
          </li>
        </ul>

        <!-- Scores (PageRank, centrality) -->
        <template v-else-if="resultKind === 'scores'">
          <table class="rank">
            <thead>
              <tr>
                <th scope="col" style="width: 16%">#</th>
                <th scope="col" style="width: 34%">Node</th>
                <th scope="col" style="width: 50%" class="num">Score</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="([key, val], idx) in visibleScores" :key="key">
                <td class="mono muted">{{ idx + 1 }}</td>
                <th scope="row" class="mono">{{ labelOf(key) }}</th>
                <td class="mono num score">{{ formatScore(val) }}</td>
              </tr>
            </tbody>
          </table>
          <button v-if="sortedAlgoResult.length > 10" class="link-btn" @click="showAllScores = !showAllScores">
            {{ showAllScores ? 'Show top 10' : `Show all ${sortedAlgoResult.length} nodes` }}
          </button>
        </template>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.app {
  height: 100vh;
  min-height: 640px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 16px;
  box-sizing: border-box;
}

/* Top bar */
.topbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 10px 12px 10px 20px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.brand h1 {
  margin: 0 10px 0 0;
  font-size: 17px;
  font-weight: 700;
  letter-spacing: -0.01em;
}

.stats {
  margin: 0;
  font: 500 13px var(--font-mono);
  color: var(--text-muted);
}

.tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 4px;
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: 12px;
}

.tab {
  min-height: 40px;
  padding: 0 14px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--text-muted);
  font-size: 14px;
  font-weight: 600;
}
.tab:hover { color: var(--text); }
.tab.active { background: var(--raised); color: var(--text); }

.toolbar {
  display: flex;
  align-items: center;
  gap: 6px;
}

.divider {
  width: 1px;
  height: 28px;
  margin: 0 6px;
  background: var(--border);
}

.run-btn { min-width: 104px; }

.credit {
  font-size: 13px;
  color: var(--text-muted);
  white-space: nowrap;
}
.credit strong { color: var(--text-2); font-weight: 600; }

/* Workspace */
.workspace {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
}

.side {
  align-self: flex-start;
  max-height: 100%;
  overflow-y: auto;
  box-sizing: border-box;
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.params { flex: 1 1 240px; max-width: 280px; }
.results { flex: 1 1 280px; max-width: 340px; }

.canvas-area {
  flex: 999 1 480px;
  min-width: 0;
  min-height: 420px;
  position: relative;
  border-radius: 14px;
  overflow: hidden;
}

.loading-bar {
  position: absolute;
  top: 0;
  left: 0;
  height: 3px;
  width: 40%;
  background: var(--accent);
  border-radius: 2px;
  animation: slide 1s ease-in-out infinite;
  z-index: 2;
}
@keyframes slide {
  from { transform: translateX(-100%); }
  to { transform: translateX(250%); }
}
@media (prefers-reduced-motion: reduce) {
  .loading-bar { animation: none; width: 100%; opacity: 0.6; }
}

/* Parameters */
.eyebrow {
  margin: 0;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--text-muted);
}

.segmented {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px;
  padding: 4px;
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: 10px;
}
.seg {
  min-height: 40px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--text-muted);
  font-size: 13px;
  font-weight: 600;
}
.seg.active { background: var(--raised); color: var(--text); }

.segmented.kind { padding: 3px; }
.segmented.kind .seg { min-height: 30px; padding: 0 10px; font-size: 12px; }

.control {
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  color: var(--text-muted);
}
.control-row {
  display: flex;
  justify-content: space-between;
}
.control-row .mono { color: var(--text); }
.control input[type="range"] { accent-color: var(--accent); }

.check {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 44px;
  font-size: 14px;
  color: var(--text-2);
  cursor: pointer;
}
.check input { width: 18px; height: 18px; accent-color: var(--accent); }

.note {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--text-faint);
}

/* Results */
.results-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.results-head .mono { font-size: 12px; }

.empty-state, .no-path {
  margin: 0;
  color: var(--text-muted);
  font-size: 14px;
  line-height: 1.5;
}

.error-state {
  padding: 14px;
  border-radius: 10px;
  background: rgba(239, 68, 68, 0.08);
  border: 1px solid rgba(239, 68, 68, 0.35);
  color: #FCA5A5;
  font-size: 14px;
  line-height: 1.5;
}

.tiles {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.tile {
  padding: 14px;
  background: var(--bg);
  border: 1px solid var(--border);
  border-radius: 10px;
}
.tile-label {
  margin: 0 0 6px;
  font-size: 12px;
  color: var(--text-muted);
}
.tile-value {
  margin: 0;
  font: 600 22px var(--font-mono);
  color: var(--text);
}
.accent-path { color: #F5B160; }
/* Words don't fit the number size in a narrow tile */
.tile-value.tile-text { font-size: 15px; line-height: 26px; overflow-wrap: anywhere; }

.sub {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-2);
}

.route {
  list-style: none;
  margin: 0;
  padding: 0;
}
.route li {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 34px;
}
.dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--path);
  flex-shrink: 0;
}
.route-node {
  flex: 1;
  font: 600 14px var(--font-mono);
}
.route .mono { font-size: 12px; }

.chips {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.chip {
  padding: 4px 8px;
  border-radius: 6px;
  background: var(--bg);
  border: 1px solid var(--border);
  font: 500 12px var(--font-mono);
}

.communities {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.community { display: flex; flex-direction: column; gap: 8px; }
.community-head { display: flex; align-items: center; gap: 10px; }
.swatch { width: 12px; height: 12px; border-radius: 50%; flex-shrink: 0; }
.community-name { flex: 1; font-size: 14px; font-weight: 600; }
.community-head .mono { font-size: 12px; }
.members {
  margin: 0;
  font: 500 12px/1.6 var(--font-mono);
  color: var(--text-muted);
  word-break: break-word;
}

.rank {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  overflow: clip;
  border: 1px solid var(--border);
  border-radius: 10px;
  font-size: 14px;
}
.rank th, .rank td {
  padding: 9px 12px;
  text-align: left;
  border-bottom: 1px solid #1E2533;
}
.rank thead th {
  background: var(--bg);
  font-size: 12px;
  font-weight: 600;
  color: var(--text-muted);
}
.rank tbody th { font-weight: 600; }
.rank tbody tr:last-child td, .rank tbody tr:last-child th { border-bottom: none; }
.rank .num { text-align: right; }
.rank .score { color: #8FB0FF; }

.link-btn {
  align-self: flex-start;
  min-height: 36px;
  padding: 0;
  border: none;
  background: none;
  color: #8FB0FF;
  font-size: 13px;
  font-weight: 600;
}
.link-btn:hover { color: #C2D3FF; }

/* Modal */
.modal-overlay {
  position: fixed;
  inset: 0;
  z-index: 1001;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(5, 7, 12, 0.7);
}
.modal {
  width: min(420px, calc(100vw - 32px));
  box-sizing: border-box;
  padding: 24px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.modal h3 { margin: 0; font-size: 17px; }
.modal-actions { display: flex; justify-content: flex-end; gap: 8px; }

.fade-enter-active, .fade-leave-active { transition: opacity 0.15s ease; }
.fade-enter-from, .fade-leave-to { opacity: 0; }
</style>
