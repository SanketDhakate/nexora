import { useState, type FormEvent } from 'react';
import { BellRing } from 'lucide-react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, ErrorBanner, Field } from '../components/ui';
import { BarChart, ProjectScope, Section, Stat, Table, Tabs, fmtBytes, fmtDate, fmtNum, type Scope } from '../components/kit';
import { ChoiceField, ChoiceMenu, timeWindows } from '../components/ChoiceMenu';
import { errMsg, useAsync } from '../components/useAsync';

interface Metrics { requests: number; errors: number; errorRate: number; p50: number; p95: number; p99: number; uptimePercent: number | null; series: { ts: string; requests: number; errors: number; avgLatencyMs: number }[] }
interface Monitor { id: string; name: string; url: string; intervalSeconds: number; expectedStatus: number; enabled: boolean; lastOk: boolean | null; lastCheckedAt: string | null }
interface Check { ok: boolean; statusCode: number | null; latencyMs: number | null; error: string | null; checkedAt: string }
interface Alert { id: string; name: string; metric: string; threshold: number; windowMinutes: number; notifyEmail: string | null; enabled: boolean; lastTriggeredAt: string | null }
interface AlertEvent { id: number; ruleName: string; message: string; createdAt: string }
interface ErrGroup { fingerprint: string; message: string; count: number; level: string; firstSeen: string; lastSeen: string; stack: string | null }
interface Resources { storageBytes: number; projects: number; requests24h: number; platform?: { heapUsedBytes: number; heapMaxBytes: number; processors: number; systemLoad: number; threads: number; databaseBytes: number } }
interface Cost { totalUsd: number; projects: { projectId: string; name: string; requests: number; storageBytes: number; aiTokens: number; requestsUsd: number; storageUsd: number; aiUsd: number; totalUsd: number }[] }

export function MonitoringPage() {
  const [tab, setTab] = useState('overview');
  return (
    <ProjectScope title="Monitoring" subtitle="Metrics, uptime checks, alerts, error tracking and cost.">
      {(s) => (<><Tabs tabs={[{ id: 'overview', label: 'Overview' }, { id: 'uptime', label: 'Uptime' }, { id: 'alerts', label: 'Alerts' }, { id: 'errors', label: 'Errors' }, { id: 'cost', label: 'Cost & resources' }]} value={tab} onChange={setTab} />
        {tab === 'overview' && <Overview s={s} />}{tab === 'uptime' && <Uptime s={s} />}{tab === 'alerts' && <Alerts s={s} />}{tab === 'errors' && <Errors s={s} />}{tab === 'cost' && <CostView s={s} />}</>)}
    </ProjectScope>
  );
}

function Overview({ s }: { s: Scope }) {
  const [hours, setHours] = useState('24');
  const q = useAsync(() => api<Metrics>(`${s.base}/observability/metrics?hours=${hours}`), [s.base, hours]);
  return (
    <Section title="Service health" state={q} action={<ChoiceMenu label="Time range" value={hours} onChange={setHours} choices={timeWindows.slice(0, 3)} align="end" className="w-36 shrink-0" />}>
      {q.data && <div className="space-y-5">
        <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-5"><Stat label="Requests" value={fmtNum(q.data.requests)} /><Stat label="Error rate" value={`${(q.data.errorRate * 100).toFixed(2)}%`} /><Stat label="p95 latency" value={`${Math.round(q.data.p95)} ms`} /><Stat label="p99 latency" value={`${Math.round(q.data.p99)} ms`} /><Stat label="Uptime" value={q.data.uptimePercent === null ? '—' : `${q.data.uptimePercent.toFixed(2)}%`} hint="from uptime checks" /></div>
        <div className="grid min-w-0 gap-3 xl:grid-cols-2">
          <BarChart label="Requests" data={q.data.series.map((p) => ({ x: new Date(p.ts).toLocaleString(), y: p.requests }))} />
          <BarChart label="Average latency (ms)" data={q.data.series.map((p) => ({ x: new Date(p.ts).toLocaleString(), y: Math.round(p.avgLatencyMs) }))} />
        </div>
        <p className="text-xs text-slate-500">Metrics are computed from gateway request logs (kept 30 days). Prometheus metrics and OpenTelemetry traces are exported by the backend — see the deployment docs.</p>
      </div>}
    </Section>
  );
}

function Uptime({ s }: { s: Scope }) {
  const q = useAsync(() => api<Monitor[]>(`${s.base}/monitors`), [s.base]);
  const [f, setF] = useState({ name: '', url: '', intervalSeconds: '60', expectedStatus: '200' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [del, setDel] = useState<Monitor | null>(null); const [sel, setSel] = useState<Monitor | null>(null);
  const canWrite = atLeast(s.role, 'DEVELOPER');
  const checks = useAsync(() => (sel ? api<Check[]>(`${s.base}/monitors/${sel.id}/checks`) : Promise.resolve([])), [sel?.id]);
  const add = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`${s.base}/monitors`, { method: 'POST', body: { name: f.name, url: f.url, intervalSeconds: Number(f.intervalSeconds), expectedStatus: Number(f.expectedStatus) } }); setF({ name: '', url: '', intervalSeconds: '60', expectedStatus: '200' }); await q.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/monitors/${del.id}`, { method: 'DELETE' }); setDel(null); if (sel?.id === del.id) setSel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="HTTP monitors" state={q}>
        <Table rows={q.data ?? []} rowKey={(m) => m.id} empty={<p className="text-sm text-slate-500">No monitors. Add one below to run checks from the Infralio backend.</p>}
          columns={[{ header: 'Name', render: (m) => <button className="text-brand-600 hover:underline" onClick={() => setSel(m)}>{m.name}</button> }, { header: 'URL', render: (m) => <span className="break-all text-xs">{m.url}</span> }, { header: 'Every', render: (m) => `${m.intervalSeconds}s` },
            { header: 'Status', render: (m) => <Badge tone={m.lastOk === null ? 'neutral' : m.lastOk ? 'good' : 'bad'}>{m.lastOk === null ? 'pending' : m.lastOk ? 'up' : 'down'}</Badge> }, { header: 'Last check', render: (m) => fmtDate(m.lastCheckedAt) }, { header: '', className: 'text-right', render: (m) => canWrite && <Button variant="ghost" onClick={() => setDel(m)}>Delete</Button> }]} />
      </Section>
      {sel && <Card title={`Recent checks — ${sel.name}`} className="mb-5" action={<Button variant="ghost" onClick={() => setSel(null)}>Close</Button>}>
        <Table rows={checks.data ?? []} rowKey={(c) => c.checkedAt} columns={[{ header: 'Time', render: (c) => fmtDate(c.checkedAt) }, { header: 'Result', render: (c) => <Badge tone={c.ok ? 'good' : 'bad'}>{c.ok ? 'up' : 'down'}</Badge> }, { header: 'HTTP', render: (c) => c.statusCode ?? '—' }, { header: 'Latency', render: (c) => (c.latencyMs === null ? '—' : `${c.latencyMs} ms`) }, { header: 'Error', render: (c) => <span className="text-xs text-slate-500">{c.error ?? ''}</span> }]} /></Card>}
      {canWrite && <Card title="Add monitor"><form onSubmit={add} className="grid gap-3 md:grid-cols-5 md:items-end"><Field label="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required /><div className="md:col-span-2"><Field label="URL" type="url" value={f.url} onChange={(e) => setF({ ...f, url: e.target.value })} required /></div><Field label="Interval (s)" type="number" min={30} value={f.intervalSeconds} onChange={(e) => setF({ ...f, intervalSeconds: e.target.value })} /><Button type="submit" loading={busy}>Add</Button></form></Card>}
      {del && <ConfirmDialog title="Delete monitor" message={`Delete "${del.name}" and its history?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

const alertMetrics = [
  { value: 'ERROR_RATE', label: 'Error rate', unit: '% of requests', description: 'Share of requests that returned errors' },
  { value: 'LATENCY_P95', label: 'p95 latency', unit: 'ms', description: 'Response time at the 95th percentile' },
  { value: 'UPTIME', label: 'Uptime', unit: '%', description: 'Share of uptime checks that passed' },
  { value: 'ERROR_COUNT', label: 'Error count', unit: 'errors', description: 'Total errors during the evaluation window' },
];

function Alerts({ s }: { s: Scope }) {
  const rules = useAsync(() => api<Alert[]>(`${s.base}/alerts`), [s.base]);
  const events = useAsync(() => api<AlertEvent[]>(`${s.base}/alert-events`), [s.base]);
  const [f, setF] = useState({ name: '', metric: 'ERROR_RATE', threshold: '5', windowMinutes: '5', notifyEmail: '' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [del, setDel] = useState<Alert | null>(null);
  const canWrite = atLeast(s.role, 'ADMIN');
  const metric = alertMetrics.find((item) => item.value === f.metric) ?? alertMetrics[0];
  const comparison = f.metric === 'UPTIME' ? 'falls below' : 'exceeds';
  const add = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`${s.base}/alerts`, { method: 'POST', body: { name: f.name, metric: f.metric, threshold: Number(f.threshold), windowMinutes: Number(f.windowMinutes), notifyEmail: f.notifyEmail || null } }); setF({ ...f, name: '' }); await rules.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/alerts/${del.id}`, { method: 'DELETE' }); setDel(null); await rules.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="Alert rules" state={rules}>
        <Table rows={rules.data ?? []} rowKey={(a) => a.id} empty={<p className="text-sm text-slate-500">No alert rules.</p>}
          columns={[{ header: 'Name', render: (a) => a.name }, { header: 'Condition', render: (a) => `${a.metric} ${a.metric === 'UPTIME' ? '<' : '>'} ${a.threshold} over ${a.windowMinutes} min` }, { header: 'Email', render: (a) => a.notifyEmail ?? '—' }, { header: 'Last fired', render: (a) => fmtDate(a.lastTriggeredAt) }, { header: '', className: 'text-right', render: (a) => canWrite && <Button variant="ghost" onClick={() => setDel(a)}>Delete</Button> }]} />
      </Section>
      {canWrite && <Card title="New alert rule" className="mb-5">
        <form onSubmit={add} className="space-y-4">
          <div className="grid items-start gap-4 sm:grid-cols-2 xl:grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)_minmax(0,0.8fr)_minmax(0,0.9fr)_minmax(0,1.3fr)]">
            <Field label="Rule name" className="h-10" placeholder="e.g. High error rate" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required />
            <ChoiceField label="Metric" value={f.metric} onChange={(value) => setF({ ...f, metric: value })} choices={alertMetrics} />
            <Field label="Threshold" className="h-10" type="number" step="any" value={f.threshold} onChange={(e) => setF({ ...f, threshold: e.target.value })} required />
            <Field label="Window (minutes)" className="h-10" type="number" min={1} value={f.windowMinutes} onChange={(e) => setF({ ...f, windowMinutes: e.target.value })} required />
            <div className="sm:col-span-2 xl:col-span-1"><Field label="Notify email (optional)" className="h-10" type="email" placeholder="ops@example.com" value={f.notifyEmail} onChange={(e) => setF({ ...f, notifyEmail: e.target.value })} /></div>
          </div>
          <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-ink-700 bg-ink-950/40 px-3.5 py-3">
            <p className="text-sm text-slate-200">{f.threshold && f.windowMinutes ? <>Alert when <strong className="font-medium text-slate-100">{metric.label}</strong> {comparison} {f.threshold} {metric.unit} over {f.windowMinutes} min.</> : 'Enter a threshold and evaluation window to define when this rule fires.'}</p>
            <Button type="submit" loading={busy}>{!busy && <BellRing size={16} aria-hidden="true" />}Create alert rule</Button>
          </div>
        </form>
      </Card>}
      <Section title="Alert history" state={events}><Table rows={events.data ?? []} rowKey={(e) => String(e.id)} empty={<p className="text-sm text-slate-500">Nothing has fired.</p>} columns={[{ header: 'Time', render: (e) => fmtDate(e.createdAt) }, { header: 'Rule', render: (e) => e.ruleName }, { header: 'Detail', render: (e) => e.message }]} /></Section>
      {del && <ConfirmDialog title="Delete alert rule" message={`Delete "${del.name}"?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Errors({ s }: { s: Scope }) {
  const allowed = atLeast(s.role, 'DEVELOPER');
  const q = useAsync(() => (allowed ? api<ErrGroup[]>(`${s.base}/observability/errors`) : Promise.resolve([])), [s.base, allowed]);
  const [open, setOpen] = useState<string | null>(null);
  return (
    <Section title="Error tracking" state={q} action={<Button variant="secondary" onClick={() => void q.reload()}>Refresh</Button>}>
      <p className="mb-3 text-xs text-slate-500">Report errors from your app with <code>POST /data/v1/errors</code> (API key scope <code>errors:write</code>) or an SDK. Identical errors are grouped by fingerprint (last 30 days).</p>
      <Table rows={q.data ?? []} rowKey={(g) => g.fingerprint} empty={<p className="text-sm text-slate-500">{allowed ? 'No errors reported.' : 'Developer role or above is required.'}</p>}
        columns={[{ header: 'Error', render: (g) => <div><button className="text-left text-brand-600 hover:underline" onClick={() => setOpen(open === g.fingerprint ? null : g.fingerprint)}>{g.message.slice(0, 120)}</button>{open === g.fingerprint && <pre className="mt-2 max-h-48 overflow-auto rounded bg-ink-900 p-2 text-xs text-slate-400">{g.stack ?? 'No stack trace'}</pre>}</div> },
          { header: 'Level', render: (g) => <Badge tone={g.level === 'FATAL' || g.level === 'ERROR' ? 'bad' : 'warn'}>{g.level}</Badge> }, { header: 'Count', render: (g) => g.count }, { header: 'Last seen', render: (g) => fmtDate(g.lastSeen) }]} />
    </Section>
  );
}

function CostView({ s }: { s: Scope }) {
  const res = useAsync(() => api<Resources>(`/orgs/${s.orgId}/resources`), [s.orgId]);
  const cost = useAsync(() => (atLeast(s.role, 'ADMIN') ? api<Cost>(`/orgs/${s.orgId}/cost`) : Promise.resolve(null)), [s.orgId, s.role]);
  return (
    <>
      <Section title="Resource utilization" state={res}>{res.data && <div className="grid grid-cols-2 gap-3 md:grid-cols-4"><Stat label="Projects" value={res.data.projects} /><Stat label="Requests (24h)" value={fmtNum(res.data.requests24h)} /><Stat label="Object storage" value={fmtBytes(res.data.storageBytes)} />
        {res.data.platform && <><Stat label="JVM heap" value={`${fmtBytes(res.data.platform.heapUsedBytes)} / ${fmtBytes(res.data.platform.heapMaxBytes)}`} /><Stat label="System load" value={res.data.platform.systemLoad.toFixed(2)} hint={`${res.data.platform.processors} CPUs`} /><Stat label="Threads" value={res.data.platform.threads} /><Stat label="Control-plane DB" value={fmtBytes(res.data.platform.databaseBytes)} /></>}</div>}
        {res.data && !res.data.platform && <p className="mt-3 text-xs text-slate-500">Platform-level CPU/memory is shown to admins of self-hosted installs.</p>}</Section>
      <Section title="Cost analytics (this month, estimate)" state={cost}>
        {!cost.data ? <p className="text-sm text-slate-500">Admin role or above is required.</p> : <>
          <p className="mb-3 text-sm text-slate-300">Estimated usage cost: <strong>${cost.data.totalUsd.toFixed(2)}</strong> <span className="text-xs text-slate-500">(metered usage × configured unit prices; not an invoice)</span></p>
          <Table rows={cost.data.projects} rowKey={(p) => p.projectId} columns={[{ header: 'Project', render: (p) => p.name }, { header: 'Requests', render: (p) => `${fmtNum(p.requests)} · $${p.requestsUsd.toFixed(2)}` }, { header: 'Storage', render: (p) => `${fmtBytes(p.storageBytes)} · $${p.storageUsd.toFixed(2)}` }, { header: 'AI tokens', render: (p) => `${fmtNum(p.aiTokens)} · $${p.aiUsd.toFixed(2)}` }, { header: 'Total', render: (p) => <strong>${p.totalUsd.toFixed(2)}</strong> }]} /></>}
      </Section>
    </>
  );
}
