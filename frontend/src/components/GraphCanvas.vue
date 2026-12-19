<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue';
import axios from 'axios';

const props = defineProps({
    sourceId: { type: String, default: '' },
    targetId: { type: String, default: '' },
    showSource: { type: Boolean, default: false },
    showTarget: { type: Boolean, default: false },
});

const emit = defineEmits(['graph-updated', 'algorithm-complete', 'loading', 'edit-failed']);

const canvas = ref(null);
const ctx = ref(null);
const size = ref({ w: 0, h: 0 });

const nodes = ref([]);
const edges = ref([]);
// Lightest weight per direction ("a>b"), from every server edge before parallel edges are merged
// for drawing. Shortest paths always take the lightest of parallel edges.
let minWeights = new Map();
const directedKey = (a, b) => `${a}>${b}`;
const recordWeight = (a, b, w) => {
    const key = directedKey(a, b);
    if (!minWeights.has(key) || w < minWeights.get(key)) minWeights.set(key, w);
};
const selectedNodeId = ref(null);
// How the last algorithm result is drawn on the graph (see setView*)
const view = ref({ kind: 'none' });
const needsRedraw = ref(true);
let animationFrameId = null;

const apiBase = import.meta.env.VITE_API_BASE || '/api/graphs'; // same origin: Vite proxies it in dev, Spring serves the page in Docker
const graphId = ref(null);
const isDirected = ref(false);
// Bumped whenever a result in flight would no longer match what's on screen
// (another algorithm picked, the graph edited or replaced); stale responses are dropped.
let runToken = 0;

// Drag state
const draggingNode = ref(null);
const isDragging = ref(false);
const dragStartPos = ref({ x: 0, y: 0 });

// Zoom/Pan state
const camera = ref({ x: 0, y: 0, zoom: 1 });
const isPanning = ref(false);
const panStart = ref({ x: 0, y: 0 });
const panCameraStart = ref({ x: 0, y: 0 });

const NODE_RADIUS = 15;
const MIN_ZOOM = 0.2;
const MAX_ZOOM = 3.0;
const ZOOM_SPEED = 0.001;

const COLORS = {
    edge: '#2B3447',
    node: '#1A2030',
    nodeBorder: '#3A4560',
    label: '#AEB8CC',
    accent: '#5B8CFF',
    path: '#F5A54A',
    pathText: '#1A1206',
    dark: '#0B0E14',
};
const COMMUNITY_COLORS = ['#5B8CFF', '#F5A54A', '#7EE0C3', '#E879A6', '#C9A2FF', '#FFD166', '#4FC3F7', '#FF8A65'];

const MONO = '"JetBrains Mono", ui-monospace, monospace';

const zoomPct = computed(() => Math.round(camera.value.zoom * 100));

// Generate random UUID v4
const uuidv4 = () => {
    return "10000000-1000-4000-8000-100000000000".replace(/[018]/g, c => {
        const byte = crypto.getRandomValues(new Uint8Array(1))[0];
        return (Number(c) ^ (byte & (15 >> (Number(c) / 4)))).toString(16);
    });
};

const requestRedraw = () => {
    needsRedraw.value = true;
};

const edgeKey = (a, b) => (a < b ? `${a}|${b}` : `${b}|${a}`);
// One drawn line per key: per direction in a directed graph, per node pair otherwise
const lineKey = (a, b) => (isDirected.value ? directedKey(a, b) : edgeKey(a, b));

// Convert screen coords to world coords
const screenToWorld = (sx, sy) => ({
    x: (sx - camera.value.x) / camera.value.zoom,
    y: (sy - camera.value.y) / camera.value.zoom
});

// Send node positions to the backend: creates nodes it doesn't know yet (isolated ones too)
// and gives A* the x/y coordinates it uses for its estimate.
const SYNC_BATCH = 5000;
const syncNodes = async (list) => {
    if (!graphId.value || list.length === 0) return;
    try {
        for (let i = 0; i < list.length; i += SYNC_BATCH) {
            await axios.post(`${apiBase}/${graphId.value}/nodes`, list.slice(i, i + SYNC_BATCH).map(n => ({
                id: n.id,
                properties: { x: n.x, y: n.y, label: n.label }
            })));
        }
    } catch (e) {
        console.error("Failed to sync node positions", e);
    }
};

const emitGraphUpdated = () => {
    emit('graph-updated', nodes.value, { edgeCount: edges.value.length, directed: isDirected.value });
};

// The backend keeps every graph in memory, so free the one we leave behind.
const deleteGraph = (id) => {
    if (!id) return;
    axios.delete(`${apiBase}/${id}`).catch(() => { /* already gone or backend down */ });
};

const switchGraph = (id) => {
    runToken++; // a result still on its way belongs to the old graph
    const previous = graphId.value;
    graphId.value = id;
    if (previous && previous !== id) deleteGraph(previous);
};

// Closing the tab can't wait for axios; a keepalive fetch survives unload.
// A page going into the back/forward cache (persisted) may come back, so it keeps its graph;
// if it never does, the backend's idle expiry frees it.
const releaseGraphOnUnload = (event) => {
    if (!graphId.value || event?.persisted) return;
    try {
        fetch(`${apiBase}/${graphId.value}`, { method: 'DELETE', keepalive: true }).catch(() => {});
    } catch { /* fetch unavailable */ }
};

// Initialize Canvas
onMounted(async () => {
    window.addEventListener('resize', resizeCanvas);
    window.addEventListener('pagehide', releaseGraphOnUnload);
    if (canvas.value) {
        ctx.value = canvas.value.getContext('2d');
        canvas.value.addEventListener('wheel', handleWheel, { passive: false });
        resizeCanvas();
        animate();
    }
    await seedRandomGraph();
});

onUnmounted(() => {
    window.removeEventListener('resize', resizeCanvas);
    window.removeEventListener('pagehide', releaseGraphOnUnload);
    if (canvas.value) {
        canvas.value.removeEventListener('wheel', handleWheel);
    }
    if (animationFrameId) {
        cancelAnimationFrame(animationFrameId);
    }
});

watch(() => [props.sourceId, props.targetId, props.showSource, props.showTarget], requestRedraw);

// Size the backing store to the device pixel ratio so lines and text stay sharp
const resizeCanvas = () => {
    if (!canvas.value) return;
    const parent = canvas.value.parentElement;
    const dpr = window.devicePixelRatio || 1;
    size.value = { w: parent.clientWidth, h: parent.clientHeight };
    canvas.value.width = Math.round(size.value.w * dpr);
    canvas.value.height = Math.round(size.value.h * dpr);
    requestRedraw();
};

const createGraph = async (directed = false) => {
    try {
        const response = await axios.post(`${apiBase}?directed=${directed}`);
        switchGraph(response.data.id);
        isDirected.value = directed;
    } catch (e) {
        console.error("Error creating graph on backend.", e);
    }
}

// ---------- Drawing ----------

const nodeStyle = (node, v) => {
    let r = NODE_RADIUS, fill = COLORS.node, stroke = COLORS.nodeBorder, text = COLORS.label, glow = null;

    if (v.kind === 'path' && v.ids.has(node.id)) {
        fill = stroke = COLORS.path; text = COLORS.pathText;
        if (node.id === v.first || node.id === v.last) { r = 18; glow = 'rgba(245,165,74,0.25)'; }
    } else if (v.kind === 'traversal' && v.order.has(node.id)) {
        // Earlier visits are brighter
        const t = 1 - v.order.get(node.id) / Math.max(1, v.order.size);
        fill = `rgba(245,165,74,${(0.25 + t * 0.75).toFixed(2)})`; stroke = COLORS.path;
        text = t > 0.5 ? COLORS.pathText : '#F3E3CC';
    } else if (v.kind === 'score') {
        const t = v.scores.get(node.id) ?? 0;
        r = 12 + t * 11;
        fill = `rgba(91,140,255,${(0.18 + t * 0.72).toFixed(2)})`; stroke = COLORS.accent;
        text = t > 0.5 ? '#06122E' : '#E6EAF2';
    } else if (v.kind === 'community' && v.colorOf.has(node.id)) {
        fill = stroke = v.colorOf.get(node.id); text = COLORS.dark;
    }

    if (draggingNode.value === node.id || selectedNodeId.value === node.id) {
        glow = 'rgba(91,140,255,0.35)'; stroke = COLORS.accent;
    }
    return { r, fill, stroke, text, glow };
};

const drawPill = (c, text, x, y, zoom, { bg, border, color, font }) => {
    const padX = 6 / zoom, h = 18 / zoom;
    c.font = font;
    const w = c.measureText(text).width + padX * 2;
    c.beginPath();
    c.roundRect(x - w / 2, y - h / 2, w, h, 5 / zoom);
    c.fillStyle = bg;
    c.fill();
    if (border) {
        c.strokeStyle = border;
        c.lineWidth = 1 / zoom;
        c.stroke();
    }
    c.fillStyle = color;
    c.textAlign = 'center';
    c.textBaseline = 'middle';
    c.fillText(text, x, y + 0.5 / zoom);
};

const draw = () => {
    if (!ctx.value || !canvas.value) return;
    const c = ctx.value;
    const cam = camera.value;
    const z = cam.zoom;
    const dpr = window.devicePixelRatio || 1;
    const v = view.value;
    const byId = new Map(nodes.value.map(n => [n.id, n]));

    c.setTransform(dpr, 0, 0, dpr, 0, 0);
    c.clearRect(0, 0, size.value.w, size.value.h);
    c.save();
    c.translate(cam.x, cam.y);
    c.scale(z, z);

    // Edges. Directed edges end in an arrowhead at the target's rim; when both directions
    // exist they bend apart so each stays visible.
    const pathLabels = [];
    const keys = new Set(edges.value.map(e => lineKey(e.source, e.target)));
    for (const edge of edges.value) {
        const s = byId.get(edge.source);
        const t = byId.get(edge.target);
        if (!s || !t || s === t) continue;

        let color = COLORS.edge, width = 1.5;
        const key = lineKey(s.id, t.id);
        const onPath = v.kind === 'path' && v.edges.has(key);
        if (onPath) {
            color = COLORS.path; width = 3;
        } else if (v.kind === 'community') {
            const cs = v.colorOf.get(s.id);
            if (cs && cs === v.colorOf.get(t.id)) { color = cs + '66'; width = 2; }
        }

        const dx = t.x - s.x, dy = t.y - s.y, d = Math.hypot(dx, dy) || 1;
        const bend = isDirected.value && keys.has(directedKey(t.id, s.id)) ? Math.min(30, d * 0.2) : 0;
        const cx = (s.x + t.x) / 2 - (dy / d) * bend, cy = (s.y + t.y) / 2 + (dx / d) * bend;

        c.beginPath();
        c.moveTo(s.x, s.y);
        let endX = t.x, endY = t.y;
        if (isDirected.value) {
            // Stop at the target's rim, along the curve's final direction
            const ex = t.x - cx, ey = t.y - cy, el = Math.hypot(ex, ey) || 1;
            const rim = nodeStyle(t, v).r / z;
            endX = t.x - (ex / el) * rim; endY = t.y - (ey / el) * rim;
        }
        c.quadraticCurveTo(cx, cy, endX, endY);
        c.strokeStyle = color;
        c.lineWidth = width / z;
        c.stroke();

        if (isDirected.value) {
            const ex = endX - cx, ey = endY - cy, el = Math.hypot(ex, ey) || 1;
            const ux = ex / el, uy = ey / el, len = (onPath ? 12 : 9) / z, half = len * 0.55;
            c.beginPath();
            c.moveTo(endX, endY);
            c.lineTo(endX - ux * len - uy * half, endY - uy * len + ux * half);
            c.lineTo(endX - ux * len + uy * half, endY - uy * len - ux * half);
            c.closePath();
            c.fillStyle = color;
            c.fill();
        }

        if (onPath) {
            // Midpoint of the curve
            pathLabels.push({ x: 0.25 * s.x + 0.5 * cx + 0.25 * t.x, y: 0.25 * s.y + 0.5 * cy + 0.25 * t.y,
                w: v.edges.get(key) ?? edge.weight });
        }
    }

    // Weights are only shown on the highlighted path, to keep the graph readable
    for (const l of pathLabels) {
        drawPill(c, l.w.toFixed(1), l.x, l.y, z, {
            bg: COLORS.dark, border: '#5A4220', color: '#F5B160', font: `600 ${11 / z}px ${MONO}`
        });
    }

    // Nodes
    for (const node of nodes.value) {
        const st = nodeStyle(node, v);
        const r = st.r / z;

        if (st.glow) {
            c.beginPath();
            c.arc(node.x, node.y, r + 5 / z, 0, Math.PI * 2);
            c.fillStyle = st.glow;
            c.fill();
        }

        c.beginPath();
        c.arc(node.x, node.y, r, 0, Math.PI * 2);
        c.fillStyle = st.fill;
        c.fill();
        c.strokeStyle = st.stroke;
        c.lineWidth = 2 / z;
        c.stroke();

        c.fillStyle = st.text;
        c.font = `600 ${(st.r >= 15 ? 11 : 10) / z}px ${MONO}`;
        c.textAlign = 'center';
        c.textBaseline = 'middle';
        c.fillText(node.label, node.x, node.y + 0.5 / z);
    }

    // Source / target tags
    const tags = [];
    if (props.showSource && props.sourceId) tags.push(['SOURCE', props.sourceId]);
    if (props.showTarget && props.targetId && props.targetId !== props.sourceId) tags.push(['TARGET', props.targetId]);
    for (const [label, id] of tags) {
        const n = byId.get(id);
        if (!n) continue;
        const r = nodeStyle(n, v).r / z;
        drawPill(c, label, n.x, n.y - r - 16 / z, z, {
            bg: COLORS.path, color: COLORS.pathText, font: `700 ${10 / z}px Inter, system-ui, sans-serif`
        });
    }

    c.restore();
};

const animate = () => {
    if (needsRedraw.value) {
        draw();
        needsRedraw.value = false;
    }
    animationFrameId = requestAnimationFrame(animate);
};

// ---------- Interaction ----------

const findNodeAt = (wx, wy) => {
    const hitRadius = (NODE_RADIUS + 3) / camera.value.zoom;
    return nodes.value.find(n => Math.hypot(n.x - wx, n.y - wy) < hitRadius);
};

const eventPos = (e) => {
    const rect = canvas.value.getBoundingClientRect();
    return { sx: e.clientX - rect.left, sy: e.clientY - rect.top };
};

const handleMouseDown = (e) => {
    if (!canvas.value) return;
    const { sx, sy } = eventPos(e);

    // Middle mouse button or ctrl+click for panning
    if (e.button === 1 || (e.button === 0 && e.ctrlKey)) {
        isPanning.value = true;
        panStart.value = { x: sx, y: sy };
        panCameraStart.value = { x: camera.value.x, y: camera.value.y };
        e.preventDefault();
        return;
    }
    if (e.button !== 0) return;

    const world = screenToWorld(sx, sy);
    const clickedNode = findNodeAt(world.x, world.y);
    if (clickedNode) {
        draggingNode.value = clickedNode.id;
        isDragging.value = false;
        dragStartPos.value = { x: world.x, y: world.y };
        requestRedraw();
    }
};

const handleMouseMove = (e) => {
    if (!canvas.value) return;
    const { sx, sy } = eventPos(e);

    if (isPanning.value) {
        camera.value.x = panCameraStart.value.x + (sx - panStart.value.x);
        camera.value.y = panCameraStart.value.y + (sy - panStart.value.y);
        requestRedraw();
        return;
    }

    if (draggingNode.value) {
        const world = screenToWorld(sx, sy);
        if (!isDragging.value && Math.hypot(world.x - dragStartPos.value.x, world.y - dragStartPos.value.y) > 3) {
            isDragging.value = true;
        }
        if (isDragging.value) {
            const node = nodes.value.find(n => n.id === draggingNode.value);
            if (node) {
                node.x = world.x;
                node.y = world.y;
                requestRedraw();
            }
        }
    }
};

const nextLabel = () => {
    let max = -1;
    for (const n of nodes.value) {
        const m = /^N(\d+)$/.exec(n.label);
        if (m) max = Math.max(max, Number(m[1]));
    }
    return 'N' + (max + 1);
};

const handleMouseUp = (e) => {
    if (!canvas.value) return;

    if (isPanning.value) {
        isPanning.value = false;
        return;
    }

    const { sx, sy } = eventPos(e);
    const world = screenToWorld(sx, sy);

    if (draggingNode.value) {
        if (isDragging.value) {
            const moved = nodes.value.find(n => n.id === draggingNode.value);
            if (moved) syncNodes([moved]);
        } else {
            // A click on a node (no drag): select it, or connect it to the selected one
            const clickedNode = findNodeAt(world.x, world.y);
            if (clickedNode) {
                if (selectedNodeId.value && selectedNodeId.value !== clickedNode.id) {
                    createEdge(selectedNodeId.value, clickedNode.id);
                    selectedNodeId.value = null;
                } else if (selectedNodeId.value === clickedNode.id) {
                    selectedNodeId.value = null;
                } else {
                    selectedNodeId.value = clickedNode.id;
                }
            }
        }
        draggingNode.value = null;
        isDragging.value = false;
        requestRedraw();
        return;
    }

    // Click on empty space: create a node
    if (e.type === 'mouseup' && e.button === 0 && !e.ctrlKey) {
        const node = { id: uuidv4(), label: nextLabel(), x: world.x, y: world.y };
        nodes.value.push(node);
        syncNodes([node]);
        selectedNodeId.value = null;
        clearResult();
        emitGraphUpdated();
    }
};

const zoomAt = (sx, sy, newZoom) => {
    const z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, newZoom));
    const wx = (sx - camera.value.x) / camera.value.zoom;
    const wy = (sy - camera.value.y) / camera.value.zoom;
    camera.value.zoom = z;
    camera.value.x = sx - wx * z;
    camera.value.y = sy - wy * z;
    requestRedraw();
};

const handleWheel = (e) => {
    e.preventDefault();
    if (!canvas.value) return;
    const { sx, sy } = eventPos(e);
    zoomAt(sx, sy, camera.value.zoom * (1 - e.deltaY * ZOOM_SPEED));
};

const zoomIn = () => zoomAt(size.value.w / 2, size.value.h / 2, camera.value.zoom * 1.25);
const zoomOut = () => zoomAt(size.value.w / 2, size.value.h / 2, camera.value.zoom / 1.25);

const handleContextMenu = (e) => {
    e.preventDefault();
};

// ---------- Graph editing ----------

// Edges being saved, so a quick second click can't send the same one twice
const pendingEdges = new Set();

const createEdge = async (sourceId, targetId) => {
    const key = lineKey(sourceId, targetId);
    const duplicate = edges.value.find(e => lineKey(e.source, e.target) === key);
    if (duplicate || pendingEdges.has(key) || !graphId.value) return;

    const source = nodes.value.find(n => n.id === sourceId);
    const target = nodes.value.find(n => n.id === targetId);
    if (!source || !target) return;

    // Draw it only once the backend has it, so the canvas never shows an edge algorithms don't see
    const distance = Math.hypot(source.x - target.x, source.y - target.y) / 10;
    const forGraph = graphId.value;
    pendingEdges.add(key);
    try {
        await axios.post(`${apiBase}/${forGraph}/edges`, [{ source: sourceId, target: targetId, weight: distance }]);
    } catch (e) {
        console.error("Failed to add edge", e);
        emit('edit-failed', 'Could not add the edge: ' + (e.response?.data || 'backend unreachable'));
        return;
    } finally {
        pendingEdges.delete(key);
    }
    if (graphId.value !== forGraph) return; // another graph was loaded meanwhile

    edges.value.push({ source: sourceId, target: targetId, weight: distance });
    recordWeight(sourceId, targetId, distance);
    if (!isDirected.value) recordWeight(targetId, sourceId, distance);
    clearResult();
    emitGraphUpdated();
};

// ---------- Algorithms ----------

const clearResult = () => {
    runToken++;
    view.value = { kind: 'none' };
    requestRedraw();
};

// Normalise a score map to 0..1 so it can drive node size and brightness
const normalise = (scores) => {
    const vals = Object.values(scores).map(Number).filter(Number.isFinite);
    const min = Math.min(...vals), max = Math.max(...vals);
    const span = max - min || 1;
    return new Map(Object.entries(scores).map(([id, s]) => [id, (Number(s) - min) / span]));
};

const lookupWeight = (a, b) => {
    const forward = minWeights.get(directedKey(a, b));
    const backward = isDirected.value ? undefined : minWeights.get(directedKey(b, a));
    const candidates = [forward, backward].filter(w => w !== undefined);
    return candidates.length ? Math.min(...candidates) : null;
};

const buildView = (algo, data) => {
    if (algo === 'dijkstra' || algo === 'astar') {
        const ids = data?.pathNodeIds || [];
        // Path edge -> the weight of the step the path actually takes
        const pathEdges = new Map();
        for (let i = 0; i < ids.length - 1; i++) {
            pathEdges.set(lineKey(ids[i], ids[i + 1]), lookupWeight(ids[i], ids[i + 1]));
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

// Extra details for the results panel that only the canvas knows (edge weights, colours)
const describeResult = (algo, data, v) => {
    if (v.kind === 'path') {
        const ids = data?.pathNodeIds || [];
        return { steps: ids.map((id, i) => ({ id, weight: i === 0 ? null : lookupWeight(ids[i - 1], id) })) };
    }
    if (v.kind === 'community') {
        const groups = new Map();
        for (const [nodeId, cid] of Object.entries(data || {})) {
            if (!groups.has(cid)) groups.set(cid, { id: cid, color: v.colorOf.get(nodeId), members: [] });
            groups.get(cid).members.push(nodeId);
        }
        return { communities: [...groups.values()].sort((a, b) => b.members.length - a.members.length) };
    }
    return {};
};

const runAlgorithm = async (algo, explicitSourceId, explicitTargetId, options = {}) => {
    if (!graphId.value || nodes.value.length < 2) return;

    const sourceNode = explicitSourceId || nodes.value[0].id;
    const targetNode = explicitTargetId || nodes.value[nodes.value.length - 1].id;

    emit('loading', true);
    const token = ++runToken;

    try {
        let url = `${apiBase}/${graphId.value}/algorithms/`;
        const params = new URLSearchParams();

        if (algo === 'dijkstra') { url += 'shortest-path/dijkstra'; params.set('source', sourceNode); params.set('target', targetNode); }
        else if (algo === 'astar') { url += 'shortest-path/astar'; params.set('source', sourceNode); params.set('target', targetNode); }
        else if (algo === 'bfs') { url += 'traversal/bfs'; params.set('source', sourceNode); }
        else if (algo === 'dfs') { url += 'traversal/dfs'; params.set('source', sourceNode); }
        else if (algo === 'pagerank') {
            url += 'pagerank';
            if (options.dampingFactor != null) params.set('dampingFactor', options.dampingFactor);
            if (options.maxIterations != null) params.set('maxIterations', options.maxIterations);
        }
        else if (algo === 'louvain') { url += 'community/louvain'; }
        else if (algo === 'closeness') { url += 'centrality/closeness'; }
        else if (algo === 'betweenness') { url += 'centrality/betweenness'; params.set('weighted', !!options.weighted); }

        const queryString = params.toString();
        if (queryString) url += '?' + queryString;

        const response = await axios.post(url);
        if (token !== runToken) return;
        const resultData = response.data.result;

        view.value = buildView(algo, resultData);
        requestRedraw();
        emit('algorithm-complete', {
            algo,
            time: response.data.executionTimeMs,
            result: resultData,
            ...describeResult(algo, resultData, view.value)
        });
    } catch (e) {
        if (token !== runToken) return;
        console.error("Algo Failed", e);
        clearResult();
        emit('algorithm-complete', { algo, time: null, result: null, error: e.response?.data || 'Algorithm failed' });
    } finally {
        emit('loading', false);
    }
};

// ---------- Layout ----------

// Fruchterman–Reingold force-directed layout: connected nodes pull together,
// all nodes push apart, so clusters separate and edges cross less.
// Nodes without edges are left out of it: nothing pulls them back, so the push would fling
// them far away and "fit to screen" would shrink the real graph. They go in rows below it.
const ISOLATED_GAP_PX = 48; // centre to centre on screen; nodes are 30 px wide

const forceLayout = (serverNodes, serverEdges) => {
    const W = Math.max(600, size.value.w || 800);
    const H = Math.max(450, size.value.h || 600);

    const index = new Map(serverNodes.map((node, i) => [node.id, i]));
    const degree = new Array(serverNodes.length).fill(0);
    for (const e of serverEdges) {
        const a = index.get(e.source), b = index.get(e.target);
        if (a === undefined || b === undefined || a === b) continue;
        degree[a]++; degree[b]++;
    }
    const linked = serverNodes.map((_, i) => i).filter(i => degree[i] > 0);
    const isolated = serverNodes.map((_, i) => i).filter(i => degree[i] === 0);
    const local = new Map(linked.map((g, i) => [g, i])); // graph index -> simulation index

    const n = linked.length;
    const k = Math.sqrt((W * H) / Math.max(1, n)) * 0.75;
    const pos = linked.map((_, i) => {
        const a = (i / Math.max(1, n)) * Math.PI * 2;
        const rad = Math.min(W, H) * 0.35 * (0.5 + Math.random() * 0.5);
        return { x: W / 2 + Math.cos(a) * rad, y: H / 2 + Math.sin(a) * rad };
    });
    const links = serverEdges
        .map(e => [local.get(index.get(e.source)), local.get(index.get(e.target))])
        .filter(([a, b]) => a !== undefined && b !== undefined && a !== b);

    // Repulsion is O(n²) per step, so do fewer steps on big graphs
    const iterations = n > 600 ? 0 : n > 200 ? 60 : 300;
    let temp = W / 10;
    for (let it = 0; it < iterations; it++) {
        const disp = pos.map(() => ({ x: 0, y: 0 }));
        for (let i = 0; i < n; i++) {
            for (let j = i + 1; j < n; j++) {
                let dx = pos[i].x - pos[j].x, dy = pos[i].y - pos[j].y;
                const d = Math.hypot(dx, dy) || 0.01;
                const f = (k * k) / d;
                dx = (dx / d) * f; dy = (dy / d) * f;
                disp[i].x += dx; disp[i].y += dy;
                disp[j].x -= dx; disp[j].y -= dy;
            }
        }
        for (const [a, b] of links) {
            let dx = pos[a].x - pos[b].x, dy = pos[a].y - pos[b].y;
            const d = Math.hypot(dx, dy) || 0.01;
            const f = (d * d) / k;
            dx = (dx / d) * f; dy = (dy / d) * f;
            disp[a].x -= dx; disp[a].y -= dy;
            disp[b].x += dx; disp[b].y += dy;
        }
        for (let i = 0; i < n; i++) {
            // Gentle pull toward the centre keeps long chains from stretching the layout
            disp[i].x -= (pos[i].x - W / 2) * 0.1;
            disp[i].y -= (pos[i].y - H / 2) * 0.1;
            const d = Math.hypot(disp[i].x, disp[i].y) || 0.01;
            pos[i].x += (disp[i].x / d) * Math.min(d, temp);
            pos[i].y += (disp[i].y / d) * Math.min(d, temp);
        }
        temp *= 0.97;
    }

    // Rows of isolated nodes, centred under the laid-out graph. Nodes are drawn at a fixed
    // screen size, so pick the spacing in screen pixels: estimate the zoom "fit to screen"
    // will choose for the graph and convert.
    const xs = pos.map(p => p.x), ys = pos.map(p => p.y);
    const minX = n ? Math.min(...xs) : W / 2, maxX = n ? Math.max(...xs) : W / 2;
    const maxY = n ? Math.max(...ys) : H / 2 - 100;
    const minY = n ? Math.min(...ys) : maxY;
    const viewW = size.value.w || W, viewH = size.value.h || H, pad = 76;
    const zoom = Math.max(MIN_ZOOM, Math.min(1.5,
        (viewW - pad * 2) / Math.max(1, maxX - minX),
        (viewH - pad * 2) / Math.max(1, maxY - minY)));
    const spacing = ISOLATED_GAP_PX / zoom;
    const perRow = Math.max(1, Math.floor(Math.max(maxX - minX, 6 * spacing) / spacing) + 1);
    const centreX = (minX + maxX) / 2;
    const top = maxY + spacing * 2;
    const final = new Array(serverNodes.length);
    linked.forEach((g, i) => { final[g] = pos[i]; });
    isolated.forEach((g, i) => {
        const row = Math.floor(i / perRow);
        const inRow = Math.min(perRow, isolated.length - row * perRow);
        const col = i % perRow;
        final[g] = { x: centreX + (col - (inRow - 1) / 2) * spacing, y: top + row * spacing };
    });

    return serverNodes.map((node, i) => ({
        id: node.id,
        label: labelFor(node),
        x: final[i].x,
        y: final[i].y
    }));
};

const shortLabel = (id) => (id.length <= 5 ? id : id.substring(0, 4));

// Prefer the label the canvas saved; fall back to a short form of the id
const labelFor = (node) => (typeof node.properties?.label === 'string' && node.properties.label) || shortLabel(node.id);

const savedPosition = (node) => {
    const x = node.properties?.x, y = node.properties?.y;
    return typeof x === 'number' && typeof y === 'number' && Number.isFinite(x) && Number.isFinite(y) ? { x, y } : null;
};

// Fit all nodes in view with some padding
const resetView = () => {
    if (nodes.value.length === 0 || !size.value.w) {
        camera.value = { x: 0, y: 0, zoom: 1 };
        requestRedraw();
        return;
    }
    const xs = nodes.value.map(n => n.x), ys = nodes.value.map(n => n.y);
    const minX = Math.min(...xs), maxX = Math.max(...xs), minY = Math.min(...ys), maxY = Math.max(...ys);
    const pad = 76; // clears the zoom controls and hint at the bottom
    const zoom = Math.max(MIN_ZOOM, Math.min(1.5,
        (size.value.w - pad * 2) / Math.max(1, maxX - minX),
        (size.value.h - pad * 2) / Math.max(1, maxY - minY)));
    camera.value = {
        zoom,
        x: size.value.w / 2 - ((minX + maxX) / 2) * zoom,
        y: size.value.h / 2 - ((minY + maxY) / 2) * zoom
    };
    requestRedraw();
};

// ---------- Loading graphs from the backend ----------

// The API paginates (max 1000 per page), so keep fetching until a short page comes back.
const PAGE_SIZE = 1000;
const fetchAllPages = async (resource) => {
    const all = [];
    for (let page = 0; ; page++) {
        const res = await axios.get(`${apiBase}/${graphId.value}/${resource}`, {
            params: { page, size: PAGE_SIZE }
        });
        const batch = res.data || [];
        all.push(...batch);
        if (batch.length < PAGE_SIZE) return all;
    }
};

// Backend edges look like { source: { id, ... }, target: { id, ... }, weight }.
// The API lists an undirected edge once. Keep one drawn line per node pair (per direction
// in a directed graph), showing the lightest of any parallel edges.
/** One drawn line per lineKey with the lightest weight of its parallel edges; fills minWeights. */
const toCanvasEdges = (serverEdges) => {
    minWeights = new Map();
    const byPair = new Map();
    for (const e of serverEdges) {
        const source = e.source?.id;
        const target = e.target?.id;
        if (!source || !target) continue;
        recordWeight(source, target, e.weight);
        const key = lineKey(source, target);
        const existing = byPair.get(key);
        if (!existing) byPair.set(key, { source, target, weight: e.weight });
        else if (e.weight < existing.weight) existing.weight = e.weight;
    }
    return [...byPair.values()];
};

const fetchGraphData = async () => {
    const [serverNodes, serverEdges] = await Promise.all([
        fetchAllPages('nodes'),
        fetchAllPages('edges')
    ]);
    edges.value = toCanvasEdges(serverEdges);

    // A saved graph keeps its own layout; otherwise lay it out and tell the backend the positions
    if (serverNodes.length > 0 && serverNodes.every(savedPosition)) {
        nodes.value = serverNodes.map(n => ({ id: n.id, label: labelFor(n), ...savedPosition(n) }));
    } else {
        nodes.value = forceLayout(serverNodes, edges.value);
        await syncNodes(nodes.value);
    }
};

const afterGraphLoaded = () => {
    selectedNodeId.value = null;
    view.value = { kind: 'none' };
    resetView();
    emitGraphUpdated();
};

const seedRandomGraph = async (directed = false) => {
    emit('loading', true);
    try {
        const response = await axios.post(`${apiBase}/seed/random?nodes=30&edges=60&directed=${directed}`);
        switchGraph(response.data.id);
        isDirected.value = directed;
        await fetchGraphData();
        afterGraphLoaded();
    } catch (e) {
        console.error("Failed to seed graph", e);
    } finally {
        emit('loading', false);
    }
};

const loadGraphId = async (id, directed = false) => {
    switchGraph(id);
    isDirected.value = directed;
    emit('loading', true);
    try {
        await fetchGraphData();
        afterGraphLoaded();
    } catch (e) {
        console.error("Load failed", e);
    } finally {
        emit('loading', false);
    }
};

/** Starts an empty graph, of the same kind as the current one unless told otherwise. */
const clearGraph = async (directed = isDirected.value) => {
    nodes.value = [];
    edges.value = [];
    minWeights = new Map();
    selectedNodeId.value = null;
    view.value = { kind: 'none' };
    camera.value = { x: 0, y: 0, zoom: 1 };
    requestRedraw();
    await createGraph(directed);
    emitGraphUpdated();
};

defineExpose({ runAlgorithm, clearGraph, clearResult, seedRandomGraph, loadGraphId, resetView, graphId });
</script>

<template>
    <div class="canvas-container">
        <canvas
            ref="canvas"
            aria-label="Graph canvas"
            @mousedown="handleMouseDown"
            @mousemove="handleMouseMove"
            @mouseup="handleMouseUp"
            @mouseleave="handleMouseUp"
            @contextmenu="handleContextMenu"
        ></canvas>

        <div class="zoom-controls">
            <button class="icon-btn" aria-label="Zoom out" title="Zoom out" @click="zoomOut">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M5 12h14"/></svg>
            </button>
            <span class="zoom-pct">{{ zoomPct }}%</span>
            <button class="icon-btn" aria-label="Zoom in" title="Zoom in" @click="zoomIn">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>
            </button>
            <button class="icon-btn" aria-label="Fit graph to screen" title="Fit graph to screen" @click="resetView">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/></svg>
            </button>
        </div>

        <p class="hint">Click to add a node · {{ isDirected ? 'Click a node, then another, to add an edge from the first' : 'Click two nodes to connect' }} · Ctrl + drag to pan</p>
    </div>
</template>

<style scoped>
.canvas-container {
    width: 100%;
    height: 100%;
    position: relative;
    overflow: hidden;
}

canvas {
    display: block;
    width: 100%;
    height: 100%;
    cursor: crosshair;
}

.zoom-controls {
    position: absolute;
    left: 12px;
    bottom: 12px;
    display: flex;
    align-items: center;
    gap: 2px;
    padding: 4px;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 12px;
}

.zoom-controls .icon-btn {
    width: 40px;
    height: 40px;
    border: none;
    background: transparent;
}

.zoom-pct {
    min-width: 52px;
    text-align: center;
    font: 500 13px var(--font-mono);
    color: var(--text-2);
}

.hint {
    position: absolute;
    right: 12px;
    bottom: 12px;
    margin: 0;
    padding: 10px 14px;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 10px;
    font-size: 12px;
    color: var(--text-muted);
    pointer-events: none;
}
</style>
