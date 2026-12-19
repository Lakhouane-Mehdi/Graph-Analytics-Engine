<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue';
import * as api from '../api/graphApi.js';
import { directedKey, lineKey as lineKeyFor, toCanvasEdges, WeightIndex } from '../graph/edges.js';
import { forceLayout, fitZoom, labelFor, savedPosition, MIN_ZOOM } from '../graph/layout.js';
import { buildView, describeResult } from '../graph/results.js';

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
// Lightest weight per direction, for labelling path steps (see graph/edges.js)
let weights = new WeightIndex();
const selectedNodeId = ref(null);
// How the last algorithm result is drawn on the graph (see setView*)
const view = ref({ kind: 'none' });
const needsRedraw = ref(true);
let animationFrameId = null;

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

// One drawn line per key: per direction in a directed graph, per node pair otherwise
const lineKey = (a, b) => lineKeyFor(a, b, isDirected.value);
const graphInfo = () => ({ directed: isDirected.value, weights });

// Convert screen coords to world coords
const screenToWorld = (sx, sy) => ({
    x: (sx - camera.value.x) / camera.value.zoom,
    y: (sy - camera.value.y) / camera.value.zoom
});

// Send node positions to the backend: creates nodes it doesn't know yet (isolated ones too)
// and gives A* the x/y coordinates it uses for its estimate.
const syncNodes = async (list) => {
    if (!graphId.value || list.length === 0) return;
    try {
        await api.upsertNodes(graphId.value, list.map(n => ({
            id: n.id,
            properties: { x: n.x, y: n.y, label: n.label }
        })));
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
    api.deleteGraph(id).catch(() => { /* already gone or backend down */ });
};

const switchGraph = (id) => {
    runToken++; // a result still on its way belongs to the old graph
    const previous = graphId.value;
    graphId.value = id;
    if (previous && previous !== id) deleteGraph(previous);
};

// A page going into the back/forward cache (persisted) may come back, so it keeps its graph;
// if it never does, the backend's idle expiry frees it.
const releaseGraphOnUnload = (event) => {
    if (!graphId.value || event?.persisted) return;
    api.deleteGraphOnUnload(graphId.value);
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
        const created = await api.createGraph(directed);
        switchGraph(created.id);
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
        await api.addEdges(forGraph, [{ source: sourceId, target: targetId, weight: distance }]);
    } catch (e) {
        console.error("Failed to add edge", e);
        emit('edit-failed', 'Could not add the edge: ' + (e.response?.data || 'backend unreachable'));
        return;
    } finally {
        pendingEdges.delete(key);
    }
    if (graphId.value !== forGraph) return; // another graph was loaded meanwhile

    edges.value.push({ source: sourceId, target: targetId, weight: distance });
    weights.record(sourceId, targetId, distance);
    clearResult();
    emitGraphUpdated();
};

// ---------- Algorithms ----------

const clearResult = () => {
    runToken++;
    view.value = { kind: 'none' };
    requestRedraw();
};

const runAlgorithm = async (algo, explicitSourceId, explicitTargetId, options = {}) => {
    if (!graphId.value || nodes.value.length < 2) return;

    const sourceNode = explicitSourceId || nodes.value[0].id;
    const targetNode = explicitTargetId || nodes.value[nodes.value.length - 1].id;

    emit('loading', true);
    const token = ++runToken;

    try {
        const response = await api.runAlgorithm(graphId.value, algo, {
            source: sourceNode,
            target: targetNode,
            ...options,
        });
        if (token !== runToken) return;
        const resultData = response.result;

        view.value = buildView(algo, resultData, graphInfo());
        requestRedraw();
        emit('algorithm-complete', {
            algo,
            time: response.executionTimeMs,
            result: resultData,
            ...describeResult(resultData, view.value, graphInfo())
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

// Fit all nodes in view with some padding
const resetView = () => {
    if (nodes.value.length === 0 || !size.value.w) {
        camera.value = { x: 0, y: 0, zoom: 1 };
        requestRedraw();
        return;
    }
    const xs = nodes.value.map(n => n.x), ys = nodes.value.map(n => n.y);
    const minX = Math.min(...xs), maxX = Math.max(...xs), minY = Math.min(...ys), maxY = Math.max(...ys);
    const zoom = fitZoom({ minX, maxX, minY, maxY }, size.value);
    camera.value = {
        zoom,
        x: size.value.w / 2 - ((minX + maxX) / 2) * zoom,
        y: size.value.h / 2 - ((minY + maxY) / 2) * zoom
    };
    requestRedraw();
};

// ---------- Loading graphs from the backend ----------

const fetchGraphData = async () => {
    const [serverNodes, serverEdges] = await Promise.all([
        api.fetchAll(graphId.value, 'nodes'),
        api.fetchAll(graphId.value, 'edges')
    ]);
    ({ edges: edges.value, weights } = toCanvasEdges(serverEdges, isDirected.value));

    // A saved graph keeps its own layout; otherwise lay it out and tell the backend the positions
    if (serverNodes.length > 0 && serverNodes.every(savedPosition)) {
        nodes.value = serverNodes.map(n => ({ id: n.id, label: labelFor(n), ...savedPosition(n) }));
    } else {
        nodes.value = forceLayout(serverNodes, edges.value, size.value);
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
        const seeded = await api.seedRandomGraph(directed);
        switchGraph(seeded.id);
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
    weights = new WeightIndex();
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
