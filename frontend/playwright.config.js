import { defineConfig } from '@playwright/test';

// End-to-end tests: a real browser against the real backend serving the built frontend
// (the Docker image in CI). Run with `npm run test:e2e`; E2E_BASE_URL points elsewhere.
export default defineConfig({
    testDir: 'e2e',
    testMatch: '*.e2e.js',
    timeout: 30_000,
    retries: process.env.CI ? 1 : 0,
    reporter: process.env.CI ? [['list'], ['github']] : 'list',
    use: {
        baseURL: process.env.E2E_BASE_URL || 'http://localhost:8080',
        // CI installs Playwright's Chromium; locally E2E_CHANNEL=msedge or chrome reuses a browser
        channel: process.env.E2E_CHANNEL || undefined,
        viewport: { width: 1440, height: 900 },
        trace: 'retain-on-failure',
    },
});
