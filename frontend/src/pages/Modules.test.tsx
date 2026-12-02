import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../api/client';
import { OrgProvider, useOrg } from '../auth/OrgContext';
import { fmtBytes } from '../components/kit';
import { BillingPage } from './Billing';
import { DatabasesPage } from './Databases';
import { RouterPage } from './Router';
import { WorkflowsPage } from './Workflows';

const ORG = { id: 'o1', name: 'Acme', slug: 'acme', role: 'OWNER', createdAt: '2026-01-01T00:00:00Z' };
const PROJECT = { id: 'p1', organizationId: 'o1', name: 'Proj', slug: 'proj', description: null, region: 'local', createdAt: '2026-01-01T00:00:00Z', environments: [] };
const json = (b: unknown, status = 200) => new Response(JSON.stringify(b), { status });

type Handler = (init?: RequestInit) => Response;
/** Longest matching path suffix wins, so '/orgs/o1/projects' does not shadow '/orgs/o1/projects/p1/workflows'. */
function mockApi(routes: Record<string, Handler | unknown>) {
  return vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const url = String(input).replace('/api/v1', '').split('?')[0];
    const key = Object.keys(routes).filter((k) => url.endsWith(k)).sort((a, b) => b.length - a.length)[0];
    if (!key) return json({ code: 'NOT_FOUND', detail: 'no mock for ' + url }, 404);
    const h = routes[key];
    return typeof h === 'function' ? (h as Handler)(init) : json(h);
  });
}

function Gate({ children }: { children: ReactElement }) { const { current } = useOrg(); return current ? children : null; }
const mount = (ui: ReactElement) => render(<MemoryRouter><OrgProvider><Gate>{ui}</Gate></OrgProvider></MemoryRouter>);
const base = { '/orgs': [ORG], '/orgs/o1/projects': [PROJECT] };

describe('console modules', () => {
  beforeEach(() => { localStorage.clear(); session.clear(); });
  afterEach(() => vi.restoreAllMocks());

  it('formats byte sizes', () => {
    expect(fmtBytes(0)).toBe('0 B'); expect(fmtBytes(1536)).toBe('1.5 KB'); expect(fmtBytes(5 * 1024 ** 3)).toBe('5.0 GB'); expect(fmtBytes(null)).toBe('—');
  });

  it('asks for a project first when the organization has none', async () => {
    mockApi({ '/orgs': [ORG], '/orgs/o1/projects': [] });
    mount(<DatabasesPage />);
    expect(await screen.findByText('Create a project first')).toBeInTheDocument();
  });

  it('Databases: empty state, and the engine picker fills the default port', async () => {
    const f = mockApi({ ...base, '/p1/databases': (init?: RequestInit) => (init?.method === 'POST' ? json({ id: 'c1' }, 201) : json([])) });
    mount(<DatabasesPage />);
    expect(await screen.findByText('No database connections')).toBeInTheDocument();
    await userEvent.click(screen.getAllByRole('button', { name: 'Add connection' })[0]);
    const dialog = await screen.findByRole('dialog');
    await userEvent.selectOptions(within(dialog).getByLabelText('Engine'), 'MONGODB');
    expect(within(dialog).getByLabelText('Port')).toHaveValue(27017);
    await userEvent.type(within(dialog).getByLabelText('Name'), 'main');
    await userEvent.type(within(dialog).getByLabelText('Host'), 'db.internal');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(f.mock.calls.some((c) => (c[1] as RequestInit | undefined)?.method === 'POST')).toBe(true));
    const post = f.mock.calls.find((c) => (c[1] as RequestInit | undefined)?.method === 'POST')!;
    expect(JSON.parse(String((post[1] as RequestInit).body))).toMatchObject({ name: 'main', engine: 'MONGODB', host: 'db.internal', port: 27017 });
  });

  it('Router: explains that connections are needed before rules', async () => {
    mockApi({ ...base, '/p1/router/rules': [], '/p1/databases': [] });
    mount(<RouterPage />);
    expect(await screen.findByText('Add a database connection first')).toBeInTheDocument();
  });

  it('Workflows: builds a definition from visual steps and posts it', async () => {
    const f = mockApi({ ...base, '/p1/workflows': (init?: RequestInit) => (init?.method === 'POST' ? json({ id: 'w1' }, 201) : json([])) });
    mount(<WorkflowsPage />);
    await screen.findByText('No workflows yet');
    await userEvent.click(screen.getAllByRole('button', { name: 'New workflow' })[0]);
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText('Name'), 'welcome');
    await userEvent.click(within(dialog).getByRole('button', { name: '+ delay' }));
    await userEvent.click(within(dialog).getByRole('button', { name: '+ http' }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(f.mock.calls.some((c) => (c[1] as RequestInit | undefined)?.method === 'POST')).toBe(true));
    const body = JSON.parse(String((f.mock.calls.find((c) => (c[1] as RequestInit | undefined)?.method === 'POST')![1] as RequestInit).body));
    expect(body.name).toBe('welcome');
    expect(body.triggerType).toBe('MANUAL');
    expect(body.definition.steps.map((s: { type: string }) => s.type)).toEqual(['log', 'delay', 'http']);
  });

  it('Workflows: surfaces a server-side validation error instead of failing silently', async () => {
    mockApi({ ...base, '/p1/workflows': (init?: RequestInit) => (init?.method === 'POST' ? json({ code: 'INVALID_DEFINITION', detail: 'step 0: url is required' }, 400) : json([])) });
    mount(<WorkflowsPage />);
    await screen.findByText('No workflows yet');
    await userEvent.click(screen.getAllByRole('button', { name: 'New workflow' })[0]);
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText('Name'), 'x');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('step 0: url is required');
  });

  it('Billing: shows usage meters and reports honestly when payments are not configured', async () => {
    mockApi({
      '/orgs': [ORG],
      '/orgs/o1/billing': { plan: 'FREE', deploymentMode: 'cloud', paymentsConfigured: false, limits: { projects: 3, apiRequests: 100000, storageBytes: 1073741824 }, usage: { projects: 1, apiRequests: 95000, storageBytes: 0 }, upcomingInvoice: [{ description: 'FREE plan', amountCents: 0 }] },
      '/billing/plans': [{ plan: 'FREE', priceCents: 0, projects: 3, apiRequests: 100000, storageBytes: 1073741824, contactSales: false }, { plan: 'PRO', priceCents: 2900, projects: 50, apiRequests: 10000000, storageBytes: 107374182400, contactSales: false }],
      '/orgs/o1/billing/invoices': [],
      '/orgs/o1/billing/plan': () => json({ code: 'PAYMENTS_NOT_CONFIGURED', detail: 'No payment provider is configured, so paid plans cannot be activated' }, 501),
    });
    mount(<BillingPage />);
    expect(await screen.findByRole('progressbar', { name: 'API requests this month' })).toHaveAttribute('aria-valuenow', '95');
    expect(screen.getByText(/No payment provider is configured on this installation/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Switch' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('paid plans cannot be activated');
  });
});
