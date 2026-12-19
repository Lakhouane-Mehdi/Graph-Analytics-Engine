// How server edges become drawn lines, and the edge weights results are labelled with.

export const directedKey = (a, b) => `${a}>${b}`;
const pairKey = (a, b) => (a < b ? `${a}|${b}` : `${b}|${a}`);

/** One drawn line per key: per direction in a directed graph, per node pair otherwise. */
export const lineKey = (a, b, directed) => (directed ? directedKey(a, b) : pairKey(a, b));

/**
 * Lightest weight per direction, from every server edge before parallel edges are merged
 * for drawing. Shortest paths always take the lightest of parallel edges.
 */
export class WeightIndex {
    #min = new Map();

    record(a, b, weight) {
        const key = directedKey(a, b);
        if (!this.#min.has(key) || weight < this.#min.get(key)) this.#min.set(key, weight);
    }

    /** Weight of the step a -> b; an undirected edge may have been recorded either way round. */
    lookup(a, b, directed) {
        const candidates = [this.#min.get(directedKey(a, b)), directed ? undefined : this.#min.get(directedKey(b, a))]
            .filter(w => w !== undefined);
        return candidates.length ? Math.min(...candidates) : null;
    }
}

/**
 * Backend edges look like { source: { id, ... }, target: { id, ... }, weight }; the API lists
 * an undirected edge once. Returns one line per lineKey with the lightest weight of its
 * parallel edges, and the weight index of all of them.
 */
export const toCanvasEdges = (serverEdges, directed) => {
    const weights = new WeightIndex();
    const byLine = new Map();
    for (const e of serverEdges) {
        const source = e.source?.id;
        const target = e.target?.id;
        if (!source || !target) continue;
        weights.record(source, target, e.weight);
        const key = lineKey(source, target, directed);
        const existing = byLine.get(key);
        if (!existing) byLine.set(key, { source, target, weight: e.weight });
        else if (e.weight < existing.weight) existing.weight = e.weight;
    }
    return { edges: [...byLine.values()], weights };
};
