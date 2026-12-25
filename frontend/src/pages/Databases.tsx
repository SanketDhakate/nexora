import { useId, useState, type FormEvent } from 'react';
import { Database, Eye, EyeOff, Flame, Leaf, Save, Search, ShieldAlert, ShieldCheck, ShieldOff, Sparkles } from 'lucide-react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field, Modal } from '../components/ui';
import { ChoiceField, type Choice } from '../components/ChoiceMenu';
import { Json, ProjectScope, Section, Table, TabsLite, TextArea, fmtBytes, fmtDate, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface Conn { id: string; name: string; engine: string; host: string; port: number; databaseName: string | null; username: string | null; sslMode: string | null; status: string | null; lastCheckedAt: string | null }
interface SchemaCol { name: string; type: string; nullable: boolean; primaryKey?: boolean }
interface SchemaTable { name: string; columns: SchemaCol[] }
interface Relation { table: string; column: string; refTable: string; refColumn: string }
interface Backup { id: string; connectionId: string; status: string; sizeBytes: number | null; error: string | null; createdAt: string; finishedAt: string | null }
interface Migration { version: number; name: string; appliedAt: string }

const ENGINE_OPTIONS: (Choice & { port: number })[] = [
  { value: 'POSTGRESQL', label: 'PostgreSQL', port: 5432, icon: <Database size={16} /> },
  { value: 'MONGODB', label: 'MongoDB', port: 27017, icon: <Leaf size={16} /> },
  { value: 'REDIS', label: 'Redis', port: 6379, icon: <Flame size={16} /> },
  { value: 'PGVECTOR', label: 'PGVector', port: 5432, icon: <Sparkles size={16} /> },
  { value: 'OPENSEARCH', label: 'OpenSearch', port: 9200, icon: <Search size={16} /> },
];
const SSL_OPTIONS: Choice[] = [
  { value: 'require', label: 'Require', icon: <ShieldCheck size={16} /> },
  { value: 'disable', label: 'Disable', icon: <ShieldOff size={16} /> },
  { value: 'verify-full', label: 'Verify full', icon: <ShieldAlert size={16} /> },
];

export function DatabasesPage() {
  return <ProjectScope title="Databases" subtitle="Connect PostgreSQL, MongoDB, Redis, pgvector and OpenSearch. Credentials are encrypted at rest.">{(s) => <Inner s={s} />}</ProjectScope>;
}

function Inner({ s }: { s: Scope }) {
  const conns = useAsync(() => api<Conn[]>(`${s.base}/databases`), [s.base]);
  const [adding, setAdding] = useState(false);
  const [sel, setSel] = useState<Conn | null>(null);
  const [del, setDel] = useState<Conn | null>(null);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<string | null>(null);
  const canWrite = atLeast(s.role, 'ADMIN');

  const test = async (c: Conn) => {
    setMsg(null);
    try { const r = await api<{ ok: boolean; error?: string; latencyMs?: number }>(`${s.base}/databases/${c.id}/test`, { method: 'POST' }); setMsg(r.ok ? `${c.name}: connected${r.latencyMs !== undefined ? ` in ${r.latencyMs} ms` : ''}` : `${c.name}: ${r.error ?? 'failed'}`); await conns.reload(); }
    catch (e) { setMsg(errMsg(e)); }
  };
  const remove = async () => {
    if (!del) return; setBusy(true);
    try { await api(`${s.base}/databases/${del.id}`, { method: 'DELETE' }); setDel(null); if (sel?.id === del.id) setSel(null); await conns.reload(); } catch (e) { setMsg(errMsg(e)); } finally { setBusy(false); }
  };

  return (
    <>
      {msg && <div className="mb-4"><ErrorBanner message={msg} /></div>}
      <Section title="Connections" state={conns} action={canWrite && <Button onClick={() => setAdding(true)}>Add connection</Button>}>
        {(conns.data ?? []).length === 0 ? <EmptyState title="No database connections" body="Add a connection to browse its schema, run queries and route traffic through the Smart Router." action={canWrite ? <Button onClick={() => setAdding(true)}>Add connection</Button> : undefined} /> :
          <Table rows={conns.data ?? []} rowKey={(c) => c.id} columns={[
            { header: 'Name', render: (c) => <button className="text-brand-600 hover:underline" onClick={() => setSel(c)}>{c.name}</button> },
            { header: 'Engine', render: (c) => <Badge>{c.engine}</Badge> },
            { header: 'Endpoint', render: (c) => `${c.host}:${c.port}${c.databaseName ? '/' + c.databaseName : ''}` },
            { header: 'Status', render: (c) => <Badge tone={c.status === 'HEALTHY' ? 'good' : c.status ? 'bad' : 'neutral'}>{c.status ?? 'untested'}</Badge> },
            { header: '', className: 'text-right', render: (c) => <span className="flex justify-end gap-2"><Button variant="secondary" onClick={() => void test(c)}>Test</Button>{canWrite && <Button variant="ghost" onClick={() => setDel(c)}>Delete</Button>}</span> },
          ]} />}
      </Section>
      {sel && <Explorer s={s} conn={sel} />}
      <Backups s={s} conns={conns.data ?? []} />
      {adding && <AddConnection s={s} onClose={() => setAdding(false)} onDone={async () => { setAdding(false); await conns.reload(); }} />}
      {del && <ConfirmDialog title="Delete connection" message={`Delete "${del.name}"? Routing rules that use it must be removed first. The database itself is not touched.`} confirmLabel="Delete" busy={busy} onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function AddConnection({ s, onClose, onDone }: { s: Scope; onClose: () => void; onDone: () => Promise<void> }) {
  const [f, setF] = useState({ name: '', engine: 'POSTGRESQL', host: '', port: '5432', databaseName: '', username: '', password: '', sslMode: 'require' });
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [showPassword, setShowPassword] = useState(false);
  const formId = useId();
  const set = (key: keyof typeof f, value: string) => setF((previous) => ({ ...previous, [key]: value }));
  const setEngine = (engine: string) => {
    const port = String(ENGINE_OPTIONS.find((option) => option.value === engine)?.port ?? 5432);
    setF((previous) => ({ ...previous, engine, port }));
  };
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setErr(null);
    try {
      await api(`${s.base}/databases`, { method: 'POST', body: { ...f, port: Number(f.port), databaseName: f.databaseName || null, username: f.username || null, password: f.password || null } });
      await onDone();
    } catch (error) {
      setErr(errMsg(error));
    } finally {
      setBusy(false);
    }
  };
  const invalid = !f.name.trim() || !f.host.trim();
  return (
    <Modal title="Add Database Connection" description="Configure your database connection details" className="console-dialog-indigo-edge max-w-lg"
      scrollClassName="[scrollbar-width:none] [&::-webkit-scrollbar]:hidden" onClose={onClose}
      footer={<div className="flex justify-end gap-2">
        <Button variant="secondary" type="button" onClick={onClose}>Cancel</Button>
        <Button type="submit" form={formId} disabled={invalid} loading={busy}>
          {!busy && <Save size={15} aria-hidden="true" />}{busy ? 'Saving…' : 'Save'}
        </Button>
      </div>}
    >
      <form id={formId} onSubmit={submit} className="space-y-2">
        <Field label="Name" id="conn-name" className="h-10" value={f.name} onChange={(e) => set('name', e.target.value)} placeholder="Enter connection name..." required />
        <ChoiceField label="Engine" value={f.engine} choices={ENGINE_OPTIONS} onChange={setEngine} />
        <div className="grid grid-cols-3 gap-3">
          <div className="col-span-2">
            <Field label="Host" id="conn-host" className="h-10" value={f.host} onChange={(e) => set('host', e.target.value)} placeholder="e.g. db.internal" required />
          </div>
          <Field label="Port" id="conn-port" className="h-10" type="number" value={f.port} onChange={(e) => set('port', e.target.value)} required />
        </div>
        <Field label="Database / index prefix" id="conn-db" className="h-10" value={f.databaseName} onChange={(e) => set('databaseName', e.target.value)} placeholder="Optional" />
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Username" id="conn-username" className="h-10" value={f.username} onChange={(e) => set('username', e.target.value)} placeholder="Enter username..." autoComplete="off" />
          <div className="relative">
            <Field label="Password" id="conn-password" className="h-10 pr-10" type={showPassword ? 'text' : 'password'} value={f.password}
              onChange={(e) => set('password', e.target.value)} placeholder="Enter password..." autoComplete="new-password" />
            <Button type="button" variant="ghost" className="absolute bottom-1 right-1 size-8 px-0"
              aria-label={showPassword ? 'Hide password' : 'Show password'} onClick={() => setShowPassword((show) => !show)}>
              {showPassword ? <EyeOff size={15} aria-hidden="true" /> : <Eye size={15} aria-hidden="true" />}
            </Button>
          </div>
        </div>
        <ChoiceField label="SSL mode" value={f.sslMode} choices={SSL_OPTIONS} onChange={(value) => set('sslMode', value)} />
        {err && <ErrorBanner message={err} />}
      </form>
    </Modal>
  );
}

function Explorer({ s, conn }: { s: Scope; conn: Conn }) {
  const [tab, setTab] = useState('schema');
  return (
    <Card title={`${conn.name} — ${conn.engine}`} className="mb-5">
      <TabsLite tabs={[{ id: 'schema', label: 'Schema' }, { id: 'query', label: 'Query' }, { id: 'migrations', label: 'Migrations' }, { id: 'stats', label: 'Stats' }]} value={tab} onChange={setTab} />
      {tab === 'schema' && <Schema s={s} conn={conn} />}
      {tab === 'query' && <Query s={s} conn={conn} />}
      {tab === 'migrations' && <Migrations s={s} conn={conn} />}
      {tab === 'stats' && <Stats s={s} conn={conn} />}
    </Card>
  );
}

function Schema({ s, conn }: { s: Scope; conn: Conn }) {
  const q = useAsync(() => api<{ tables?: SchemaTable[]; relations?: Relation[]; [k: string]: unknown }>(`${s.base}/databases/${conn.id}/schema`), [conn.id]);
  if (q.loading) return <p className="text-sm text-slate-500">Loading schema…</p>;
  if (q.error) return <ErrorBanner message={q.error} onRetry={() => void q.reload()} />;
  const tables = q.data?.tables;
  const rels = (t: string) => (q.data?.relations ?? []).filter((r) => r.table === t);
  if (!tables) return <Json value={q.data} />;
  if (tables.length === 0) return <p className="text-sm text-slate-500">No tables found.</p>;
  return (
    <div className="grid gap-3 md:grid-cols-2 lg:grid-cols-3" aria-label="Entity relationship view">
      {tables.map((t) => (
        <div key={t.name} className="rounded-xl border border-ink-600 bg-ink-900">
          <p className="border-b border-ink-700 px-3 py-1.5 text-sm font-semibold text-slate-100">{t.name}</p>
          <ul className="px-3 py-2 text-xs">
            {t.columns.map((c) => <li key={c.name} className="flex justify-between gap-2 py-0.5"><span className={c.primaryKey ? 'font-semibold text-warn' : 'text-slate-300'}>{c.primaryKey ? '🔑 ' : ''}{c.name}</span><span className="text-slate-500">{c.type}{c.nullable ? '?' : ''}</span></li>)}
          </ul>
          {rels(t.name).length > 0 && <ul className="border-t border-ink-700 px-3 py-2 text-xs text-brand-600">{rels(t.name).map((f) => <li key={f.column + f.refTable}>{f.column} → {f.refTable}.{f.refColumn}</li>)}</ul>}
        </div>
      ))}
    </div>
  );
}

function Query({ s, conn }: { s: Scope; conn: Conn }) {
  const sql = conn.engine === 'REDIS';
  const [text, setText] = useState(sql ? 'GET key' : conn.engine === 'MONGODB' ? '{"target":"collection","operation":"SELECT","limit":20}' : 'SELECT 1');
  const [res, setRes] = useState<unknown>(null); const [err, setErr] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  const canWrite = atLeast(s.role, 'ADMIN');
  const [write, setWrite] = useState(false);
  const run = async () => {
    setBusy(true); setErr(null); setRes(null);
    try {
      let body: unknown;
      if (conn.engine === 'REDIS') body = { operation: 'COMMAND', command: text.trim().split(/\s+/) };
      else if (conn.engine === 'MONGODB' || conn.engine === 'OPENSEARCH') body = JSON.parse(text);
      else body = { operation: write ? 'RAW_WRITE' : 'RAW_READ', statement: text };
      setRes(await api(`${s.base}/databases/${conn.id}/query`, { method: 'POST', body }));
    } catch (e) { setErr(errMsg(e)); } finally { setBusy(false); }
  };
  return (
    <div className="space-y-3">
      <TextArea label={conn.engine === 'REDIS' ? 'Command' : conn.engine === 'MONGODB' || conn.engine === 'OPENSEARCH' ? 'Request (JSON)' : 'SQL'} mono rows={5} value={text} onChange={(e) => setText(e.target.value)} />
      <div className="flex items-center gap-3">
        <Button onClick={() => void run()} loading={busy}>Run</Button>
        {canWrite && (conn.engine === 'POSTGRESQL' || conn.engine === 'PGVECTOR') && <label className="flex items-center gap-2 text-xs text-slate-400"><input type="checkbox" checked={write} onChange={(e) => setWrite(e.target.checked)} /> Allow writes (runs in a transaction)</label>}
      </div>
      {err && <ErrorBanner message={err} />}
      {res !== null && <Json value={res} />}
    </div>
  );
}

function Migrations({ s, conn }: { s: Scope; conn: Conn }) {
  const list = useAsync(() => api<Migration[]>(`${s.base}/databases/${conn.id}/migrations`), [conn.id]);
  const [v, setV] = useState('1'); const [name, setName] = useState(''); const [sql, setSql] = useState('');
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const canWrite = atLeast(s.role, 'ADMIN');
  const apply = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    try { await api(`${s.base}/databases/${conn.id}/migrations`, { method: 'POST', body: { version: Number(v), name, sql } }); setName(''); setSql(''); setV(String(Number(v) + 1)); await list.reload(); }
    catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  if (conn.engine !== 'POSTGRESQL' && conn.engine !== 'PGVECTOR') return <p className="text-sm text-slate-500">Versioned migrations are available for PostgreSQL connections.</p>;
  return (
    <div className="space-y-4">
      <Table rows={list.data ?? []} rowKey={(m) => String(m.version)} empty={<p className="text-sm text-slate-500">No migrations applied through Infralio yet.</p>}
        columns={[{ header: 'Version', render: (m) => m.version }, { header: 'Name', render: (m) => m.name }, { header: 'Applied', render: (m) => fmtDate(m.appliedAt) }]} />
      {canWrite && (
        <form onSubmit={apply} className="space-y-3 rounded-xl border border-ink-700 p-4">
          <p className="text-sm font-medium text-slate-200">Apply a migration</p>
          <div className="grid grid-cols-4 gap-3"><Field label="Version" type="number" min={1} value={v} onChange={(e) => setV(e.target.value)} required /><div className="col-span-3"><Field label="Name" value={name} onChange={(e) => setName(e.target.value)} required /></div></div>
          <TextArea label="SQL" mono rows={6} value={sql} onChange={(e) => setSql(e.target.value)} required />
          <p className="text-xs text-slate-500">Runs in a single transaction and is recorded; a version can only be applied once.</p>
          {err && <ErrorBanner message={err} />}
          <Button type="submit" loading={busy}>Apply</Button>
        </form>
      )}
    </div>
  );
}

function Stats({ s, conn }: { s: Scope; conn: Conn }) {
  const q = useAsync(() => api<Record<string, unknown>>(`${s.base}/databases/${conn.id}/stats`), [conn.id]);
  if (q.loading) return <p className="text-sm text-slate-500">Loading…</p>;
  if (q.error) return <ErrorBanner message={q.error} onRetry={() => void q.reload()} />;
  return <Json value={q.data} />;
}

function Backups({ s, conns }: { s: Scope; conns: Conn[] }) {
  const q = useAsync(() => api<Backup[]>(`${s.base}/backups`), [s.base]);
  const [busy, setBusy] = useState<string | null>(null); const [err, setErr] = useState<string | null>(null);
  const [restore, setRestore] = useState<Backup | null>(null);
  const pg = conns.filter((c) => c.engine === 'POSTGRESQL' || c.engine === 'PGVECTOR');
  const canWrite = atLeast(s.role, 'ADMIN');
  const start = async (id: string) => { setBusy(id); setErr(null); try { await api(`${s.base}/databases/${id}/backups`, { method: 'POST' }); await q.reload(); } catch (e) { setErr(errMsg(e)); } finally { setBusy(null); } };
  const doRestore = async () => { if (!restore) return; setBusy(restore.id); try { await api(`${s.base}/backups/${restore.id}/restore?confirm=true`, { method: 'POST' }); setRestore(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setRestore(null); } finally { setBusy(null); } };
  const nameOf = (id: string) => conns.find((c) => c.id === id)?.name ?? id.slice(0, 8);
  return (
    <Section title="Backups" state={q} action={canWrite && pg.length > 0 && <div className="flex gap-2">{pg.map((c) => <Button key={c.id} variant="secondary" loading={busy === c.id} onClick={() => void start(c.id)}>Back up {c.name}</Button>)}</div>}>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Table rows={q.data ?? []} rowKey={(b) => b.id} empty={<p className="text-sm text-slate-500">{pg.length ? 'No backups yet.' : 'Backups are available for PostgreSQL connections (uses pg_dump).'}</p>}
        columns={[
          { header: 'Connection', render: (b) => nameOf(b.connectionId) },
          { header: 'Status', render: (b) => <Badge tone={b.status === 'SUCCEEDED' ? 'good' : b.status === 'FAILED' ? 'bad' : 'warn'}>{b.status}</Badge> },
          { header: 'Size', render: (b) => fmtBytes(b.sizeBytes) },
          { header: 'Started', render: (b) => fmtDate(b.createdAt) },
          { header: 'Note', render: (b) => <span className="text-xs text-slate-500">{b.error ?? ''}</span> },
          { header: '', className: 'text-right', render: (b) => canWrite && b.status === 'SUCCEEDED' ? <Button variant="ghost" onClick={() => setRestore(b)}>Restore…</Button> : null },
        ]} />
      {restore && <ConfirmDialog title="Restore backup" message="This overwrites objects in the target database with the contents of this backup. This cannot be undone." confirmLabel="Restore" busy={busy === restore.id} onConfirm={() => void doRestore()} onCancel={() => setRestore(null)} />}
    </Section>
  );
}
