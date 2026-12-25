import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../api/client';
import { AuthProvider } from '../auth/AuthContext';
import { OrgProvider, useOrg } from '../auth/OrgContext';
import { fmtBytes } from '../components/kit';
import { BillingPage } from './Billing';
import { DatabasesPage } from './Databases';
import { DeploymentsPage } from './Deployments';
import { ProjectsPage } from './Projects';
import { RouterPage } from './Router';
import { TeamPage } from './Team';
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

  it('keeps focus in the new project description while typing and submits the full text', async () => {
    const fetch = mockApi({ ...base, '/orgs/o1/projects': (init?: RequestInit) => init?.method === 'POST' ? json(PROJECT, 201) : json([]) });
    mount(<ProjectsPage />);
    await userEvent.click((await screen.findAllByRole('button', { name: 'New project' }))[0]);
    const dialog = within(await screen.findByRole('dialog', { name: 'New project' }));
    const name = dialog.getByLabelText('Name');
    const description = dialog.getByLabelText('Description');
    await userEvent.type(name, 'Infralio');
    await userEvent.type(description, 'Internal platform\nBuyer demo');
    expect(description).toHaveFocus();
    expect(description).toHaveValue('Internal platform\nBuyer demo');
    expect(name).toHaveValue('Infralio');
    await userEvent.click(dialog.getByRole('button', { name: 'Create project' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const post = fetch.mock.calls.find(([, init]) => init?.method === 'POST');
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({ name: 'Infralio', description: 'Internal platform\nBuyer demo' });
  });

  it('lets users select a deployment environment with the keyboard inside the dialog', async () => {
    const user = userEvent.setup();
    const fetch = mockApi({
      ...base,
      '/p1/deployments': (init?: RequestInit) => init?.method === 'POST' ? json({}, 201) : json([]),
      '/p1/environments': [{ id: 'dev', name: 'development', kind: 'DEVELOPMENT' }, { id: 'prod', name: 'production', kind: 'PRODUCTION' }],
      '/orgs/o1/integrations': [],
    });
    mount(<DeploymentsPage />);
    await user.click(await screen.findByRole('button', { name: 'New deployment' }));
    const dialog = within(await screen.findByRole('dialog', { name: 'New deployment' }));
    const environment = dialog.getByRole('button', { name: 'Environment: development' });
    environment.focus();
    await user.keyboard('{ArrowDown}');
    const menu = within(await dialog.findByRole('menu'));
    await waitFor(() => expect(menu.getByRole('menuitemradio', { name: 'No environment' })).toHaveFocus());
    await user.keyboard('{End}{Enter}');
    expect(dialog.getByRole('button', { name: 'Environment: production' })).toBeInTheDocument();
    await user.type(dialog.getByLabelText('Version'), '1.4.2');
    await user.click(dialog.getByRole('button', { name: 'Deploy' }));
    await waitFor(() => expect(fetch.mock.calls.some(([, init]) => init?.method === 'POST')).toBe(true));
    const post = fetch.mock.calls.find(([, init]) => init?.method === 'POST');
    expect(JSON.parse(String(post?.[1]?.body))).toMatchObject({ version: '1.4.2', environmentId: 'prod' });
  });

  it('protects the last owner and makes Leave available after another member becomes an owner', async () => {
    const user = userEvent.setup();
    const owner = { id: 'u1', displayName: 'Owner One', email: 'owner@example.com' };
    const auth = { user: owner, accessToken: 'access', refreshToken: 'refresh', expiresInSeconds: 900 };
    const colleague = { userId: 'u2', displayName: 'Second Member', email: 'second@example.com', role: 'DEVELOPER' };
    session.set(auth);
    mockApi({
      ...base,
      '/auth/refresh': auth,
      '/me': owner,
      '/orgs/o1/members': () => json([{ ...owner, userId: owner.id, role: 'OWNER' }, colleague]),
      '/orgs/o1/members/u2': (init?: RequestInit) => {
        colleague.role = JSON.parse(String(init?.body)).role;
        return new Response(null, { status: 204 });
      },
    });
    mount(<AuthProvider><TeamPage /></AuthProvider>);
    expect(await screen.findByText('Assign the Owner role to another member before you change your role or leave.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Leave organization' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Role for owner@example.com: Owner' })).not.toBeInTheDocument();

    const role = screen.getByRole('button', { name: 'Role for second@example.com: Developer' });
    role.focus();
    await user.keyboard('{ArrowDown}');
    const viewer = await screen.findByRole('menuitemradio', { name: /^Viewer/ });
    await waitFor(() => expect(viewer).toHaveFocus());
    await user.keyboard('{End}{Enter}');
    expect(await screen.findByRole('button', { name: 'Leave organization' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Role for owner@example.com: Owner' })).toBeInTheDocument();
  });

  it('Databases: empty state, and the engine picker fills the default port', async () => {
    const f = mockApi({ ...base, '/p1/databases': (init?: RequestInit) => (init?.method === 'POST' ? json({ id: 'c1' }, 201) : json([])) });
    mount(<DatabasesPage />);
    expect(await screen.findByText('No database connections')).toBeInTheDocument();
    await userEvent.click(screen.getAllByRole('button', { name: 'Add connection' })[0]);
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Engine: PostgreSQL' }));
    await userEvent.click(within(dialog).getByRole('menuitemradio', { name: 'MongoDB' }));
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
    await userEvent.click(within(dialog).getByRole('button', { name: 'Wait' }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'HTTP request' }));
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
