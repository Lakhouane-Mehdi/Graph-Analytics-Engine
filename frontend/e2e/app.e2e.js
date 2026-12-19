import { test, expect } from '@playwright/test';

// Each test starts on a fresh page, which seeds its own random 30-node graph.

const stats = (page) => page.locator('.stats');
const results = (page) => page.getByLabel('Results');

// Any error in the browser console fails the test, even if the assertions pass
let errors;

test.beforeEach(async ({ page }) => {
    errors = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
    await page.goto('/');
    await expect(stats(page)).toHaveText(/^30 nodes · \d+ edges? · undirected$/);
});

test.afterEach(async () => {
    expect(errors, 'browser console errors').toEqual([]);
});

test('finds a shortest path and lists its steps', async ({ page }) => {
    await page.getByRole('button', { name: 'Run' }).click();

    await expect(results(page)).toContainText(/Dijkstra · \d+ ms/);
    const cost = await page.locator('.tile-value').first().innerText();
    if (cost === 'Unreachable') {
        await expect(results(page)).toContainText('No path exists');
    } else {
        // Each step shows "+w = running total"; the last total is the path cost
        const lastStep = await page.locator('.route li').last().innerText();
        expect(Number(lastStep.split('=').pop())).toBeCloseTo(Number(cost), 0);
    }
});

test('puts every node in exactly one community', async ({ page }) => {
    await page.getByRole('tab', { name: 'Communities' }).click();
    await page.getByRole('button', { name: 'Run' }).click();

    await expect(results(page)).toContainText(/Louvain · \d+ ms/);
    const sizes = await page.locator('.community-head .mono').allInnerTexts();
    expect(sizes.length).toBeGreaterThan(0);
    expect(sizes.reduce((sum, s) => sum + parseInt(s, 10), 0)).toBe(30);
});

test('ranks nodes by closeness and by PageRank', async ({ page }) => {
    await page.getByRole('tab', { name: 'Centrality' }).click();
    await page.getByRole('button', { name: 'Run' }).click();
    await expect(results(page)).toContainText(/Closeness · \d+ ms/);
    await expect(page.locator('table.rank tbody tr')).toHaveCount(10);

    await page.getByRole('tab', { name: 'PageRank' }).click();
    await page.getByRole('button', { name: 'Run' }).click();
    await expect(results(page)).toContainText(/PageRank · \d+ ms/);
    const scores = (await page.locator('table.rank .score').allInnerTexts()).map(Number);
    expect(scores).toEqual([...scores].sort((a, b) => b - a));
});

test('switches to a directed graph and traverses it', async ({ page }) => {
    await page.getByRole('radio', { name: 'Directed', exact: true }).click();
    await expect(stats(page)).toHaveText(/^30 nodes · \d+ edges? · directed$/);
    await expect(page.getByText('Click a node, then another')).toBeVisible();

    await page.getByRole('tab', { name: 'Traversal' }).click();
    await page.getByRole('button', { name: 'Run' }).click();
    await expect(results(page)).toContainText(/BFS · \d+ ms/);
    const visited = Number(await page.locator('.tile-value').first().innerText());
    const unreached = Number(await page.locator('.tile-value').nth(1).innerText());
    expect(visited).toBeGreaterThanOrEqual(1);
    expect(visited + unreached).toBe(30);
});

test('adds a node by clicking the canvas', async ({ page }) => {
    const canvas = page.getByLabel('Graph canvas');
    const box = await canvas.boundingBox();
    await page.mouse.click(box.x + 40, box.y + box.height - 120); // a corner the layout leaves empty
    await expect(stats(page)).toHaveText(/^31 nodes/);
});

test('saves a graph and loads it back', async ({ page }) => {
    const name = `e2e-${Date.now()}`;
    const before = await stats(page).innerText();

    await page.getByRole('button', { name: 'Save graph' }).click();
    await page.getByRole('dialog').getByRole('textbox').fill(name);
    await page.getByRole('button', { name: 'Confirm' }).click();
    await expect(page.getByRole('dialog')).toBeHidden();

    await page.getByRole('button', { name: 'Generate random graph' }).click();
    await page.getByRole('button', { name: 'Load graph' }).click();
    await page.getByRole('dialog').getByRole('textbox').fill(name);
    await page.getByRole('button', { name: 'Confirm' }).click();
    await expect(stats(page)).toHaveText(before);
});
