import { useEffect, useRef, useState, type FormEvent, type InputHTMLAttributes, type ReactNode } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import * as DropdownMenu from '@radix-ui/react-dropdown-menu';
import { Check, ChevronDown, Database, Eye, EyeOff, Flame, Leaf, Loader2, Lock, Save, Search, ShieldAlert, ShieldCheck, ShieldOff, Sparkles, User, X, type LucideIcon } from 'lucide-react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field } from '../components/ui';
import { Json, ProjectScope, Section, Table, TabsLite, TextArea, fmtBytes, fmtDate, type Scope } from '../components/kit';
import { cn as cx } from '../lib/cn';
import { errMsg, useAsync } from '../components/useAsync';

interface Conn { id: string; name: string; engine: string; host: string; port: number; databaseName: string | null; username: string | null; sslMode: string | null; status: string | null; lastCheckedAt: string | null }
interface SchemaCol { name: string; type: string; nullable: boolean; primaryKey?: boolean }
interface SchemaTable { name: string; columns: SchemaCol[] }
interface Relation { table: string; column: string; refTable: string; refColumn: string }
interface Backup { id: string; connectionId: string; status: string; sizeBytes: number | null; error: string | null; createdAt: string; finishedAt: string | null }
interface Migration { version: number; name: string; appliedAt: string }

const ENGINES = [['POSTGRESQL', 5432], ['MONGODB', 27017], ['REDIS', 6379], ['PGVECTOR', 5432], ['OPENSEARCH', 9200]] as const;

const EASE = [0.22, 1, 0.36, 1] as const;

interface SelectOption { value: string; label: string; Icon: LucideIcon }

const ENGINE_OPTIONS: SelectOption[] = [
  { value: 'POSTGRESQL', label: 'PostgreSQL', Icon: Database },
  { value: 'MONGODB', label: 'MongoDB', Icon: Leaf },
  { value: 'REDIS', label: 'Redis', Icon: Flame },
  { value: 'PGVECTOR', label: 'PGVector', Icon: Sparkles },
  { value: 'OPENSEARCH', label: 'OpenSearch', Icon: Search },
];
const SSL_OPTIONS: SelectOption[] = [
  { value: 'require', label: 'Require', Icon: ShieldCheck },
  { value: 'disable', label: 'Disable', Icon: ShieldOff },
  { value: 'verify-full', label: 'Verify full', Icon: ShieldAlert },
];

/** Visual label + input shared by the connection modal's text fields. */
function GlowField({ label, htmlFor, children }: { label: string; htmlFor?: string; children: ReactNode }) {
  return (
    <div>
      <label htmlFor={htmlFor} className="mb-1.5 block text-xs font-medium text-slate-500">{label}</label>
      {children}
    </div>
  );
}

function GlowInput({ icon: Icon, className, ...rest }: InputHTMLAttributes<HTMLInputElement> & { icon?: LucideIcon }) {
  return (
    <div className="relative">
      {Icon && <Icon size={15} strokeWidth={1.75} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-500" />}
      <input {...rest}
        className={cx(
          'w-full rounded-lg border border-ink-600 bg-ink-900 px-3.5 py-2.5 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60',
          Icon ? 'pl-9' : '', className,
        )} />
    </div>
  );
}

function PasswordField({ id, value, onChange }: { id: string; value: string; onChange: (v: string) => void }) {
  const [show, setShow] = useState(false);
  return (
    <div className="relative">
      <Lock size={15} strokeWidth={1.75} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-500" />
      <input id={id} type={show ? 'text' : 'password'} value={value} autoComplete="new-password" placeholder="Enter password..."
        onChange={(e) => onChange(e.target.value)}
        className="w-full rounded-lg border border-ink-600 bg-ink-900 py-2.5 pl-9 pr-10 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60" />
      <button type="button" onClick={() => setShow((v) => !v)} aria-label={show ? 'Hide password' : 'Show password'}
        className="absolute right-2.5 top-1/2 -translate-y-1/2 text-slate-500 transition-colors hover:text-slate-200">
        {show ? <EyeOff size={15} strokeWidth={1.75} /> : <Eye size={15} strokeWidth={1.75} />}
      </button>
    </div>
  );
}

/**
 * Custom dropdown (checkmark, icons, animated open/close), styled with the app's shared
 * ink/slate/brand tokens so it matches every other surface. Keeps a visually hidden native
 * <select> in sync so the field stays a real, labelled, keyboard- and form-tooling-compatible
 * control (existing tests / autofill / screen readers that prefer native semantics), while the
 * visible control is the Radix-powered listbox.
 */
function PremiumSelect({ id, label, value, options, onChange }: { id: string; label: string; value: string; options: SelectOption[]; onChange: (v: string) => void }) {
  const current = options.find((o) => o.value === value) ?? options[0];
  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-xs font-medium text-slate-500">{label}</label>
      <select id={id} tabIndex={-1} className="sr-only" value={value} onChange={(e) => onChange(e.target.value)}>
        {options.map((o) => <option key={o.value} value={o.value}>{o.value}</option>)}
      </select>
      <DropdownMenu.Root>
        <DropdownMenu.Trigger asChild>
          <button type="button" aria-label={`${label}: ${current.label}`}
            className="flex w-full items-center gap-2.5 rounded-lg border border-ink-600 bg-ink-900 px-3.5 py-2.5 text-sm text-slate-100 transition-colors hover:border-ink-700 focus:border-brand-500/60 focus:outline-none">
            <current.Icon size={16} strokeWidth={1.75} className="shrink-0 text-slate-400" />
            <span className="flex-1 text-left">{current.label}</span>
            <ChevronDown size={15} strokeWidth={1.75} className="shrink-0 text-slate-500" />
          </button>
        </DropdownMenu.Trigger>
        <DropdownMenu.Portal>
          <DropdownMenu.Content align="start" sideOffset={6} className="z-[70]" style={{ width: 'var(--radix-dropdown-menu-trigger-width)' }}>
            <motion.div initial={{ opacity: 0, y: -4, scale: 0.98 }} animate={{ opacity: 1, y: 0, scale: 1 }} exit={{ opacity: 0, y: -4, scale: 0.98 }}
              transition={{ duration: 0.14, ease: EASE }}
              className="surface surface-elevated overflow-hidden rounded-xl p-1.5">
              {options.map((o) => {
                const active = o.value === value;
                return (
                  <DropdownMenu.Item key={o.value} onSelect={() => onChange(o.value)}
                    className={cx('flex cursor-pointer items-center gap-2.5 rounded-lg px-2.5 py-2 text-sm outline-none transition-colors',
                      active ? 'bg-brand-100 text-slate-50' : 'text-slate-300 hover:bg-ink-800 hover:text-slate-100')}>
                    <o.Icon size={15} strokeWidth={1.75} className={active ? 'text-brand-500' : 'text-slate-500'} />
                    <span className="flex-1">{o.label}</span>
                    {active && <Check size={14} strokeWidth={2} className="text-brand-500" />}
                  </DropdownMenu.Item>
                );
              })}
            </motion.div>
          </DropdownMenu.Content>
        </DropdownMenu.Portal>
      </DropdownMenu.Root>
    </div>
  );
}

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
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const set = (k: string, v: string) => setF((p) => ({ ...p, [k]: v }));
  const setEngine = (engine: string) => { set('engine', engine); set('port', String(ENGINES.find((x) => x[0] === engine)?.[1] ?? 5432)); };
  const dialogRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const prev = document.activeElement as HTMLElement | null;
    dialogRef.current?.querySelector<HTMLElement>('input,button')?.focus();
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    document.addEventListener('keydown', onKey);
    return () => { document.removeEventListener('keydown', onKey); prev?.focus(); };
  }, [onClose]);
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    try { await api(`${s.base}/databases`, { method: 'POST', body: { ...f, port: Number(f.port), databaseName: f.databaseName || null, username: f.username || null, password: f.password || null } }); await onDone(); }
    catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  const invalid = !f.name.trim() || !f.host.trim();
  return (
    <AnimatePresence>
      <motion.div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm"
        initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.18 }}
        onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
        <motion.div ref={dialogRef} role="dialog" aria-modal="true" aria-label="Add database connection"
          initial={{ opacity: 0, y: 10, scale: 0.97 }} animate={{ opacity: 1, y: 0, scale: 1 }} exit={{ opacity: 0, y: 6, scale: 0.98 }}
          transition={{ duration: 0.2, ease: EASE }}
          className="surface surface-elevated relative max-h-[90vh] w-full max-w-lg overflow-y-auto rounded-2xl">
          <form onSubmit={submit} className="relative">
            <div className="flex items-start gap-3.5 border-b border-ink-700 px-6 py-5">
              <div className="grid h-10 w-10 shrink-0 place-items-center rounded-xl bg-gradient-to-br from-signature-from to-signature-to">
                <Database size={18} strokeWidth={1.75} className="text-btn-text" />
              </div>
              <div className="min-w-0 flex-1 pt-0.5">
                <h2 className="text-base font-semibold text-slate-50">Add Database Connection</h2>
                <p className="mt-0.5 text-sm text-slate-400">Configure your database connection details</p>
              </div>
              <button type="button" onClick={onClose} aria-label="Close"
                className="grid h-8 w-8 shrink-0 place-items-center rounded-full text-slate-400 transition-colors hover:bg-ink-800 hover:text-slate-100">
                <X size={16} strokeWidth={1.75} />
              </button>
            </div>

            <div className="space-y-4 px-6 py-5">
              <GlowField label="Name" htmlFor="conn-name">
                <GlowInput id="conn-name" value={f.name} onChange={(e) => set('name', e.target.value)} placeholder="Enter connection name..." required />
              </GlowField>

              <PremiumSelect id="conn-engine" label="Engine" value={f.engine} options={ENGINE_OPTIONS} onChange={setEngine} />

              <div className="grid grid-cols-3 gap-3">
                <div className="col-span-2">
                  <GlowField label="Host" htmlFor="conn-host"><GlowInput id="conn-host" value={f.host} onChange={(e) => set('host', e.target.value)} placeholder="e.g. db.internal" required /></GlowField>
                </div>
                <GlowField label="Port" htmlFor="conn-port"><GlowInput id="conn-port" type="number" value={f.port} onChange={(e) => set('port', e.target.value)} required /></GlowField>
              </div>

              <GlowField label="Database / index prefix" htmlFor="conn-db">
                <GlowInput id="conn-db" value={f.databaseName} onChange={(e) => set('databaseName', e.target.value)} placeholder="Optional" />
              </GlowField>

              <div className="grid gap-4 sm:grid-cols-2">
                <GlowField label="Username" htmlFor="conn-username">
                  <GlowInput id="conn-username" icon={User} value={f.username} onChange={(e) => set('username', e.target.value)} placeholder="Enter username..." autoComplete="off" />
                </GlowField>
                <GlowField label="Password" htmlFor="conn-password">
                  <PasswordField id="conn-password" value={f.password} onChange={(v) => set('password', v)} />
                </GlowField>
              </div>

              <PremiumSelect id="conn-ssl" label="SSL mode" value={f.sslMode} options={SSL_OPTIONS} onChange={(v) => set('sslMode', v)} />

              {err && <ErrorBanner message={err} />}
            </div>

            <div className="flex justify-end gap-2.5 border-t border-ink-700 px-6 py-4">
              <button type="button" onClick={onClose}
                className="rounded-lg border border-ink-700 bg-transparent px-4 py-2 text-sm font-medium text-slate-300 transition-colors hover:bg-ink-800 hover:text-slate-100">
                Cancel
              </button>
              <motion.button type="submit" disabled={invalid || busy} whileTap={invalid || busy ? undefined : { scale: 0.97 }}
                className="inline-flex items-center gap-2 rounded-lg bg-btn-bg px-4 py-2 text-sm font-medium text-btn-text shadow-[inset_0_1px_0_rgb(255_255_255_/_0.15)] transition-colors hover:bg-btn-hover disabled:cursor-not-allowed disabled:opacity-40">
                {busy ? <Loader2 size={15} className="animate-spin" /> : <Save size={15} strokeWidth={1.75} />}
                {busy ? 'Saving…' : 'Save'}
              </motion.button>
            </div>
          </form>
        </motion.div>
      </motion.div>
    </AnimatePresence>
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
      <Table rows={list.data ?? []} rowKey={(m) => String(m.version)} empty={<p className="text-sm text-slate-500">No migrations applied through NEXORA yet.</p>}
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
