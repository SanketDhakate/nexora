import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { test } from 'node:test';
import { chromium } from 'playwright';

const consoleUrl = process.env.INFRALIO_E2E_URL ?? 'http://localhost:5173';

test('a new user can create a project, make an API request, and recover their session', { timeout: 120000 }, async () => {
  const browser = await chromium.launch({ channel: process.env.INFRALIO_E2E_BROWSER_CHANNEL });
  try {
    const context = await browser.newContext();
    const page = await context.newPage();
    const email = `onboarding-${randomUUID()}@example.com`;
    await page.goto(`${consoleUrl}/register`);
    await page.getByLabel('Name', { exact: true }).fill('Browser Test');
    await page.getByLabel('Email').fill(email);
    await page.getByLabel('Password').fill('browser-test-password-123');
    await page.getByRole('button', { name: 'Create account' }).click();

    await page.getByLabel('Organization name').fill(`Browser Test Org ${randomUUID().slice(0, 8)}`);
    await page.getByRole('button', { name: 'Create organization' }).click();
    await page.getByRole('link', { name: 'Create your first project' }).click();
    const createProject = page.getByRole('dialog', { name: 'New project' });
    await createProject.getByLabel('Name', { exact: true }).fill('Browser Test Project');
    const [createdProject] = await Promise.all([
      page.waitForResponse((res) => res.request().method() === 'POST' && new URL(res.url()).pathname.endsWith('/projects')),
      createProject.getByRole('button', { name: 'Create project' }).click(),
    ]);
    assert.equal(createdProject.status(), 201);
    await page.waitForURL(/\/projects\/[\w-]+$/);
    const projectUrl = page.url();

    await page.getByRole('button', { name: 'Create test key' }).click();
    const testKey = page.getByRole('dialog', { name: 'Test your API key' });
    const [writing, reading] = await Promise.all([
      page.waitForResponse((res) => res.request().method() === 'PUT' && res.url().includes('/data/v1/cache/first-request-')),
      page.waitForResponse((res) => res.request().method() === 'GET' && res.url().includes('/data/v1/cache/first-request-')),
      testKey.getByRole('button', { name: 'Run test request' }).click(),
    ]);
    assert.equal(writing.status(), 204);
    assert.equal(reading.status(), 200);
    await testKey.getByText('HTTP 200 · Hello from Infralio').waitFor();
    await testKey.getByRole('button', { name: 'Done' }).click();

    await page.route('**/api/v1/auth/refresh', (route) => route.fulfill({ status: 503, body: 'Service unavailable' }), { times: 1 });
    await page.reload();
    const error = page.getByRole('alert').filter({ hasText: 'Could not restore your session' });
    await error.waitFor();
    assert.equal(page.url(), projectUrl);
    await error.getByRole('button', { name: 'Retry' }).click();
    await page.getByRole('heading', { name: 'Browser Test Project' }).waitFor();

    const secondTab = await context.newPage();
    await Promise.all([page.reload(), secondTab.goto(projectUrl)]);
    await Promise.all([page, secondTab].map((tab) => tab.getByRole('heading', { name: 'Browser Test Project' }).waitFor()));

    // These paths share a prefix with proxied API paths (/data, /api) and must still load the console directly.
    for (const [path, heading] of [['/databases', 'Databases'], ['/api-management', 'API Management']]) {
      const loaded = await page.goto(`${consoleUrl}${path}`);
      assert.equal(loaded.status(), 200);
      await page.getByRole('heading', { name: heading, exact: true, level: 1 }).waitFor();
    }
  } finally {
    await browser.close();
  }
});
