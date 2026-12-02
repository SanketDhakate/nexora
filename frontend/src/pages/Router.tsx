import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, ConfirmDialog, EmptyState, ErrorBanner, Field, Modal } from '../components/ui';
import { Card } from '../components/ui';
import { Json, ProjectScope, Section, Select, Table, TextArea, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface Rule {
  id: string; name: string; priority: number; operation: string; targetPattern: string; primaryConnectionId: string; fallbackConnectionId: string | null;
  cacheTtlSeconds: number; timeoutMs: number; enabled: boolean;
  stats?: { requests: number; errors: number; failovers: number; cacheHits: number; avgLatencyMs: number };
}
interface Conn { id: string; name: string; engine: string }

export function RouterPage() {
  return <ProjectScope title="Smart Data Router" subtitle="Route reads and writes across databases with rules, caching, retry and failover. Writes are never retried or failed over.">{(s) => <Inner s={s} />}</ProjectScope>;
}

function Inner({ s }: { s: Scope }) {
  const rules = useAsync(() => api<Rule[]>(`${s.base}/router/rules`), [s.base]);
  const conns = useAsync(() => api<Conn[]>(`${s.base}/databases`), [s.base]);
  const [edit, setEdit] = useState<Rule | 'new' | null>(null);
  const [del, setDel] = useState<Rule | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const canWrite = atLeast(s.role, 'ADMIN');
  const name = (id: string | null) => conns.data?.find((c) => c.id === id)?.name ?? (id ? id.slice(0, 8) : '—');

  const remove = async () => { if (!del) return; try { await api(`${s.base}/router/rules/${del.id}`, { method: 'DELETE' }); setDel(null); await rules.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  const toggle = async (r: Rule) => { try { await api(`${s.base}/router/rules/${r.id}`, { method: 'PUT', body: { ...r, enabled: !r.enabled } }); await rules.reload(); } catch (e) { setErr(errMsg(e)); } };

  return (
    <>
      {err && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <Section title="Routing rules" state={rules} action={canWrite && <Button onClick={() => setEdit('new')} disabled={(conns.data ?? []).length === 0}>Add rule</Button>}>
        {(conns.data ?? []).length === 0 ? <EmptyState title="Add a database connection first" body="Rules route traffic to connections from the Databases page." /> :
          (rules.data ?? []).length === 0 ? <EmptyState title="No rules yet" body="Without a matching rule, data-plane queries return NO_ROUTE. Rules are evaluated by priority (lowest first); the first match wins." /> :
            <Table rows={rules.data ?? []} rowKey={(r) => r.id} columns={[
              { header: 'Pri', render: (r) => r.priority },
              { header: 'Rule', render: (r) => <div><p className="font-medium text-slate-100">{r.name}</p><p className="text-xs text-slate-500">{r.operation} · {r.targetPattern}</p></div> },
              { header: 'Primary → Fallback', render: (r) => `${name(r.primaryConnectionId)} → ${name(r.fallbackConnectionId)}` },
              { header: 'Cache', render: (r) => (r.cacheTtlSeconds ? `${r.cacheTtlSeconds}s` : 'off') },
              { header: 'Traffic (since start)', render: (r) => r.stats ? <span className="text-xs">{r.stats.requests} req · {r.stats.errors} err · {r.stats.failovers} failover · {r.stats.cacheHits} cached · {r.stats.avgLatencyMs} ms avg</span> : '—' },
              { header: 'State', render: (r) => <Badge tone={r.enabled ? 'good' : 'neutral'}>{r.enabled ? 'enabled' : 'disabled'}</Badge> },
              { header: '', className: 'text-right', render: (r) => canWrite && <span className="flex justify-end gap-1"><Button variant="ghost" onClick={() => void toggle(r)}>{r.enabled ? 'Disable' : 'Enable'}</Button><Button variant="ghost" onClick={() => setEdit(r)}>Edit</Button><Button variant="ghost" onClick={() => setDel(r)}>Delete</Button></span> },
            ]} />}
      </Section>
      <Tester s={s} />
      {edit && <RuleForm s={s} rule={edit === 'new' ? null : edit} conns={conns.data ?? []} onClose={() => setEdit(null)} onDone={async () => { setEdit(null); await rules.reload(); }} />}
      {del && <ConfirmDialog title="Delete rule" message={`Delete "${del.name}"? Matching traffic will return NO_ROUTE unless another rule matches.`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function RuleForm({ s, rule, conns, onClose, onDone }: { s: Scope; rule: Rule | null; conns: Conn[]; onClose: () => void; onDone: () => Promise<void> }) {
  const [f, setF] = useState({ name: rule?.name ?? '', priority: String(rule?.priority ?? 100), operation: rule?.operation ?? 'ANY', targetPattern: rule?.targetPattern ?? '*',
    primaryConnectionId: rule?.primaryConnectionId ?? conns[0]?.id ?? '', fallbackConnectionId: rule?.fallbackConnectionId ?? '', cacheTtlSeconds: String(rule?.cacheTtlSeconds ?? 0), timeoutMs: String(rule?.timeoutMs ?? 5000) });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const set = (k: string, v: string) => setF((p) => ({ ...p, [k]: v }));
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    const body = { name: f.name, priority: Number(f.priority), operation: f.operation, targetPattern: f.targetPattern, primaryConnectionId: f.primaryConnectionId,
      fallbackConnectionId: f.fallbackConnectionId || null, cacheTtlSeconds: Number(f.cacheTtlSeconds), timeoutMs: Number(f.timeoutMs), enabled: rule?.enabled ?? true };
    try { await api(rule ? `${s.base}/router/rules/${rule.id}` : `${s.base}/router/rules`, { method: rule ? 'PUT' : 'POST', body }); await onDone(); }
    catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  return (
    <Modal title={rule ? 'Edit rule' : 'Add rule'} onClose={onClose}>
      <form onSubmit={submit} className="space-y-3">
        <Field label="Name" value={f.name} onChange={(e) => set('name', e.target.value)} required />
        <div className="grid grid-cols-2 gap-3">
          <Select label="Operation" value={f.operation} onChange={(e) => set('operation', e.target.value)}><option>ANY</option><option>READ</option><option>WRITE</option></Select>
          <Field label="Priority" type="number" value={f.priority} onChange={(e) => set('priority', e.target.value)} hint="Lower runs first" />
        </div>
        <Field label="Target pattern" value={f.targetPattern} onChange={(e) => set('targetPattern', e.target.value)} hint="Table/collection/key glob, e.g. orders* or *" required />
        <Select label="Primary" value={f.primaryConnectionId} onChange={(e) => set('primaryConnectionId', e.target.value)}>{conns.map((c) => <option key={c.id} value={c.id}>{c.name} ({c.engine})</option>)}</Select>
        <Select label="Fallback (reads only)" value={f.fallbackConnectionId} onChange={(e) => set('fallbackConnectionId', e.target.value)}><option value="">None</option>{conns.map((c) => <option key={c.id} value={c.id}>{c.name} ({c.engine})</option>)}</Select>
        <div className="grid grid-cols-2 gap-3"><Field label="Cache TTL (s)" type="number" min={0} value={f.cacheTtlSeconds} onChange={(e) => set('cacheTtlSeconds', e.target.value)} hint="0 = off, reads only" /><Field label="Timeout (ms)" type="number" min={100} value={f.timeoutMs} onChange={(e) => set('timeoutMs', e.target.value)} /></div>
        {err && <ErrorBanner message={err} />}
        <div className="flex justify-end gap-2"><Button type="button" variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" loading={busy}>Save</Button></div>
      </form>
    </Modal>
  );
}

function Tester({ s }: { s: Scope }) {
  const [text, setText] = useState('{\n  "target": "users",\n  "operation": "SELECT",\n  "limit": 10\n}');
  const [res, setRes] = useState<unknown>(null); const [err, setErr] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  const run = async () => { setBusy(true); setErr(null); setRes(null); try { setRes(await api(`${s.base}/router/execute`, { method: 'POST', body: JSON.parse(text) })); } catch (e) { setErr(errMsg(e)); } finally { setBusy(false); } };
  return (
    <Card title="Try a request" className="mb-5">
      <p className="mb-3 text-xs text-slate-500">Runs through the real router (rules, cache, failover). The response shows which rule and connection served it. Reads need Developer, writes need Admin.</p>
      <TextArea label="Request (JSON)" mono rows={6} value={text} onChange={(e) => setText(e.target.value)} />
      <div className="mt-3"><Button onClick={() => void run()} loading={busy}>Execute</Button></div>
      {err && <div className="mt-3"><ErrorBanner message={err} /></div>}
      {res !== null && <div className="mt-3"><Json value={res} /></div>}
    </Card>
  );
}
