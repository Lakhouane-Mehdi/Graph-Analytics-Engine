// Where nodes go on the canvas: force-directed layout, saved positions and fit-to-screen.

export const MIN_ZOOM = 0.2;
const MAX_FIT_ZOOM = 1.5;
const FIT_PADDING = 76; // clears the zoom controls and hint at the bottom

/** The zoom that fits these world bounds in a view of this size, with padding. */
export const fitZoom = ({ minX, maxX, minY, maxY }, view) => Math.max(MIN_ZOOM, Math.min(MAX_FIT_ZOOM,
    (view.w - FIT_PADDING * 2) / Math.max(1, maxX - minX),
    (view.h - FIT_PADDING * 2) / Math.max(1, maxY - minY)));

// Fruchterman–Reingold force-directed layout: connected nodes pull together,
// all nodes push apart, so clusters separate and edges cross less.
// Nodes without edges are left out of it: nothing pulls them back, so the push would fling
// them far away and "fit to screen" would shrink the real graph. They go in rows below it.
const ISOLATED_GAP_PX = 48; // centre to centre on screen; nodes are 30 px wide

export const forceLayout = (serverNodes, serverEdges, view) => {
    const W = Math.max(600, view.w || 800);
    const H = Math.max(450, view.h || 600);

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
    const zoom = fitZoom({ minX, maxX, minY, maxY }, { w: view.w || W, h: view.h || H });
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
export const labelFor = (node) => (typeof node.properties?.label === 'string' && node.properties.label) || shortLabel(node.id);

export const savedPosition = (node) => {
    const x = node.properties?.x, y = node.properties?.y;
    return typeof x === 'number' && typeof y === 'number' && Number.isFinite(x) && Number.isFinite(y) ? { x, y } : null;
};
