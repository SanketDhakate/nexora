import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field } from '../components/ui';
import { BarChart, ProjectScope, SecretModal, Section, Stat, Table, Tabs, fmtDate, fmtNum, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';
import { ChoiceField, ChoiceMenu, timeWindows } from '../components/ChoiceMenu';

interface Metrics { requests: number; errors: number; clientErrors: number; errorRate: number; p50: number; p95: number; p99: number; uptimePercent: number | null; series: { ts: string; requests: number; errors: number; avgLatencyMs: number }[] }
interface LogRow { id: number; method: string; path: string; status: number; latencyMs: number; apiKeyId: string | null; ip: string | null; createdAt: string }
interface Hook { id: string; url: string; events: string[]; enabled: boolean; createdAt: string }
interface Delivery { id: string; eventType: string; status: string; attempts: number; lastStatusCode: number | null; lastError: string | null; createdAt: string }

export function ApiManagementPage() {
  const [tab, setTab] = useState('analytics');
  return (
    <ProjectScope title="API Management" subtitle="Gateway analytics, request logs, webhooks and the API explorer.">
      {(s) => (
        <>
          <Tabs tabs={[{ id: 'analytics', label: 'Analytics' }, { id: 'logs', label: 'Request logs' }, { id: 'webhooks', label: 'Webhooks' }, { id: 'explorer', label: 'API reference' }]} value={tab} onChange={setTab} />
          {tab === 'analytics' && <Analytics s={s} />}
          {tab === 'logs' && <Logs s={s} />}
          {tab === 'webhooks' && <Webhooks s={s} />}
          {tab === 'explorer' && <Reference />}
        </>
      )}
    </ProjectScope>
  );
}

function Analytics({ s }: { s: Scope }) {
  const [hours, setHours] = useState('24');
  const q = useAsync(() => api<Metrics>(`${s.base}/observability/metrics?hours=${hours}`), [s.base, hours]);
  return (
    <Section title="Gateway traffic" state={q} action={<ChoiceMenu label="Time range" value={hours} onChange={setHours} choices={timeWindows} align="end" className="w-36 shrink-0" />}>
      {q.data && (
        <div className="space-y-5">
          <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-5">
            <Stat label="Requests" value={fmtNum(q.data.requests)} /><Stat label="5xx errors" value={fmtNum(q.data.errors)} hint={`${(q.data.errorRate * 100).toFixed(2)}%`} />
            <Stat label="p50 latency" value={`${Math.round(q.data.p50)} ms`} /><Stat label="p95 latency" value={`${Math.round(q.data.p95)} ms`} /><Stat label="p99 latency" value={`${Math.round(q.data.p99)} ms`} />
          </div>
          {q.data.requests === 0 ? <EmptyState title="No traffic in this window" body="Call the data plane with an API key (see API reference) and requests will appear here." /> : <div className="grid min-w-0 gap-3 xl:grid-cols-2">
            <BarChart label="Requests" data={q.data.series.map((p) => ({ x: new Date(p.ts).toLocaleString(), y: p.requests }))} />
            <BarChart label="5xx errors" tone="bad" data={q.data.series.map((p) => ({ x: new Date(p.ts).toLocaleString(), y: p.errors }))} />
          </div>}
        </div>
      )}
    </Section>
  );
}

function Logs({ s }: { s: Scope }) {
  const [cls, setCls] = useState(''); const [path, setPath] = useState('');
  const [applied, setApplied] = useState({ cls: '', path: '' });
  const allowed = atLeast(s.role, 'DEVELOPER');
  const q = useAsync(() => (allowed ? api<LogRow[]>(`${s.base}/observability/logs?limit=200${applied.cls ? `&statusClass=${applied.cls}` : ''}${applied.path ? `&path=${encodeURIComponent(applied.path)}` : ''}`) : Promise.resolve([])), [s.base, applied.cls, applied.path, allowed]);
  return (
    <Section title="Request logs" state={q} action={<form aria-label="Filter request logs" className="grid w-full gap-2 sm:w-auto sm:grid-cols-[9.25rem_minmax(0,11rem)_auto] sm:items-end sm:gap-3" onSubmit={(e) => { e.preventDefault(); setApplied({ cls, path }); }}>
      <ChoiceField label="Status" value={cls} onChange={setCls} choices={[
        { value: '', label: 'All statuses' },
        { value: '2xx', label: '2xx · Success' },
        { value: '4xx', label: '4xx · Client error' },
        { value: '5xx', label: '5xx · Server error' },
      ]} />
      <Field label="Path contains" className="h-10" value={path} onChange={(e) => setPath(e.target.value)} placeholder="/data/v1" />
      <Button type="submit" variant="secondary" className="h-10">Apply filters</Button>
    </form>}>
      {!allowed ? <p className="text-sm text-slate-500">Developer role or above is required to view logs.</p> :
        <Table rows={q.data ?? []} rowKey={(r) => String(r.id)} empty={<p className="text-sm text-slate-500">No matching requests (logs are kept for 30 days).</p>}
          columns={[{ header: 'Time', render: (r) => <span className="text-xs">{fmtDate(r.createdAt)}</span> }, { header: 'Method', render: (r) => r.method }, { header: 'Path', render: (r) => <code className="text-xs">{r.path}</code> },
            { header: 'Status', render: (r) => <Badge tone={r.status >= 500 ? 'bad' : r.status >= 400 ? 'warn' : 'good'}>{r.status}</Badge> }, { header: 'Latency', render: (r) => `${r.latencyMs} ms` }, { header: 'IP', render: (r) => <span className="text-xs">{r.ip ?? ''}</span> }]} />}
    </Section>
  );
}

function Webhooks({ s }: { s: Scope }) {
  const allowed = atLeast(s.role, 'DEVELOPER'); const canWrite = atLeast(s.role, 'ADMIN');
  const q = useAsync(() => (allowed ? api<Hook[]>(`${s.base}/webhooks`) : Promise.resolve([])), [s.base, allowed]);
  const [url, setUrl] = useState(''); const [events, setEvents] = useState(''); const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const [secret, setSecret] = useState<string | null>(null); const [del, setDel] = useState<Hook | null>(null); const [view, setView] = useState<Hook | null>(null); const [note, setNote] = useState<string | null>(null);
  const create = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    try { const r = await api<{ secret: string }>(`${s.base}/webhooks`, { method: 'POST', body: { url, events: events.split(',').map((x) => x.trim()).filter(Boolean) } }); setSecret(r.secret); setUrl(''); setEvents(''); await q.reload(); }
    catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  const test = async (h: Hook) => { setNote(null); try { await api(`${s.base}/webhooks/${h.id}/test`, { method: 'POST' }); setNote(`Test event queued for ${h.url}`); } catch (e) { setErr(errMsg(e)); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/webhooks/${del.id}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}{note && <p className="mb-3 text-sm text-good">{note}</p>}
      <Section title="Outbound webhooks" state={q}>
        <p className="mb-3 text-xs text-slate-500">Events are POSTed as JSON with a <code>X-Infralio-Signature: t=…,v1=HMAC-SHA256</code> header; failures retry with backoff (6 attempts). Event names: <code>api_key.created</code>, <code>deployment.*</code>, <code>alert.triggered</code>, <code>error.reported</code>, <code>workflow.failed</code> and your own via <code>/data/v1/events</code>.</p>
        <Table rows={q.data ?? []} rowKey={(h) => h.id} empty={<p className="text-sm text-slate-500">No webhooks configured.</p>}
          columns={[{ header: 'URL', render: (h) => <span className="break-all text-xs">{h.url}</span> }, { header: 'Events', render: (h) => h.events.join(', ') }, { header: '', className: 'text-right', render: (h) => <span className="flex justify-end gap-1"><Button variant="ghost" onClick={() => setView(h)}>Deliveries</Button>{canWrite && <><Button variant="ghost" onClick={() => void test(h)}>Test</Button><Button variant="ghost" onClick={() => setDel(h)}>Delete</Button></>}</span> }]} />
      </Section>
      {canWrite && <Card title="Add webhook"><form onSubmit={create} className="grid gap-3 md:grid-cols-3 md:items-end"><Field label="HTTPS URL" type="url" value={url} onChange={(e) => setUrl(e.target.value)} required /><Field label="Events (comma separated, blank = all)" value={events} onChange={(e) => setEvents(e.target.value)} /><Button type="submit" loading={busy}>Add</Button></form></Card>}
      {view && <Deliveries s={s} hook={view} onClose={() => setView(null)} />}
      {secret && <SecretModal title="Signing secret" secret={secret} note="Use this to verify webhook signatures. It will not be shown again." onClose={() => setSecret(null)} />}
      {del && <ConfirmDialog title="Delete webhook" message={`Stop sending events to ${del.url}?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Deliveries({ s, hook, onClose }: { s: Scope; hook: Hook; onClose: () => void }) {
  const q = useAsync(() => api<Delivery[]>(`${s.base}/webhooks/${hook.id}/deliveries`), [hook.id]);
  return (
    <Card title={`Deliveries — ${hook.url}`} action={<Button variant="ghost" onClick={onClose}>Close</Button>} className="mt-5">
      {q.error ? <ErrorBanner message={q.error} onRetry={() => void q.reload()} /> :
        <Table rows={q.data ?? []} rowKey={(d) => d.id} empty={<p className="text-sm text-slate-500">No deliveries yet.</p>}
          columns={[{ header: 'Event', render: (d) => d.eventType }, { header: 'Status', render: (d) => <Badge tone={d.status === 'DELIVERED' ? 'good' : d.status === 'FAILED' ? 'bad' : 'warn'}>{d.status}</Badge> }, { header: 'Attempts', render: (d) => d.attempts }, { header: 'HTTP', render: (d) => d.lastStatusCode ?? '—' }, { header: 'Error', render: (d) => <span className="text-xs text-slate-500">{d.lastError ?? ''}</span> }, { header: 'Created', render: (d) => fmtDate(d.createdAt) }]} />}
    </Card>
  );
}

const ENDPOINTS: [string, string, string][] = [
  ['POST', '/data/v1/db/query', 'database:read | database:write'], ['GET/PUT/DELETE', '/data/v1/cache/{key}', 'cache:read | cache:write'],
  ['POST/GET/DELETE', '/data/v1/storage/objects · /object · /signed-url', 'storage:read | storage:write'], ['POST', '/data/v1/realtime/publish', 'realtime:publish'],
  ['POST', '/data/v1/notifications/send', 'notifications:send'], ['POST', '/data/v1/workflows/{id}/run', 'workflows:trigger'], ['POST', '/data/v1/events', 'events:publish'],
  ['POST', '/data/v1/errors', 'errors:write'], ['GET', '/data/v1/secrets/{name}', 'secrets:read'], ['POST', '/data/v1/auth/signup · signin · verify', 'auth:users'],
  ['POST', '/data/v1/ai/chat · embeddings · documents · documents/query', 'ai:invoke'], ['POST', '/mcp', 'per tool (database:read, ai:invoke, notifications:send)'], ['WS', '/ws?apiKey=…', 'realtime:subscribe | realtime:publish'],
];
function Reference() {
  return (
    <Card title="Data-plane API">
      <p className="mb-3 text-sm text-slate-400">Authenticate with <code>Authorization: Bearer nxk_…</code> or <code>X-API-Key</code>. Create keys on the <Link className="text-brand-600 underline" to="/projects">project page</Link>. Each key is limited by scope and rate-limited per minute. Full OpenAPI docs: <a className="text-brand-600 underline" href="/swagger-ui.html" target="_blank" rel="noreferrer">/swagger-ui.html</a>.</p>
      <Table rows={ENDPOINTS} rowKey={(e) => e[1]} columns={[{ header: 'Method', render: (e) => <code className="text-xs">{e[0]}</code> }, { header: 'Path', render: (e) => <code className="text-xs">{e[1]}</code> }, { header: 'Scope', render: (e) => <span className="text-xs">{e[2]}</span> }]} />
    </Card>
  );
}
