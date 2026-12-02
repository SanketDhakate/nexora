import { useEffect, useMemo, useState, type ReactNode, type SelectHTMLAttributes, type TextareaHTMLAttributes } from 'react';
import { FolderClosed } from 'lucide-react';
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip as RTooltip, XAxis, YAxis } from 'recharts';
import { api } from '../api/client';
import type { Project, Role } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Card, EmptyState, ErrorBanner, Modal, PageHeader, Spinner, Button } from './ui';
import { useAsync } from './useAsync';

export const fmtBytes = (n: number | null | undefined) => {
  if (n === null || n === undefined) return '—';
  const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; let v = n;
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
  return `${v.toFixed(i === 0 ? 0 : 1)} ${u[i]}`;
};
export const fmtDate = (s: string | null | undefined) => (s ? new Date(s).toLocaleString() : '—');
export const fmtNum = (n: number | null | undefined) => (n === null || n === undefined ? '—' : n.toLocaleString());

const inputCls = 'w-full rounded-lg border border-ink-600 bg-ink-900 px-3 py-2 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60';

export function Select({ label, children, ...rest }: SelectHTMLAttributes<HTMLSelectElement> & { label: string }) {
  const id = rest.id ?? 's-' + label.toLowerCase().replace(/\W+/g, '-');
  return (
    <div>
      <label htmlFor={id} className="mb-1 block text-xs font-medium text-slate-500">{label}</label>
      <select id={id} {...rest} className={inputCls}>{children}</select>
    </div>
  );
}

export function TextArea({ label, mono, ...rest }: TextareaHTMLAttributes<HTMLTextAreaElement> & { label: string; mono?: boolean }) {
  const id = rest.id ?? 't-' + label.toLowerCase().replace(/\W+/g, '-');
  return (
    <div>
      <label htmlFor={id} className="mb-1 block text-xs font-medium text-slate-500">{label}</label>
      <textarea id={id} {...rest} className={inputCls + (mono ? ' font-mono text-xs' : '')} />
    </div>
  );
}

export function TabsLite({ tabs, value, onChange }: { tabs: { id: string; label: string }[]; value: string; onChange: (id: string) => void }) {
  return (
    <div role="tablist" className="mb-5 flex flex-wrap gap-1 border-b border-ink-700">
      {tabs.map((t) => (
        <button key={t.id} role="tab" aria-selected={value === t.id} onClick={() => onChange(t.id)}
          className={`-mb-px border-b-2 px-3 py-2 text-sm transition-colors ${value === t.id ? 'border-brand-500 text-slate-100' : 'border-transparent text-slate-500 hover:text-slate-200'}`}>{t.label}</button>
      ))}
    </div>
  );
}

export const Tabs = TabsLite;

export interface Column<T> { header: string; render: (row: T) => ReactNode; className?: string }
export function Table<T>({ rows, columns, empty, rowKey }: { rows: T[]; columns: Column<T>[]; empty?: ReactNode; rowKey: (row: T) => string }) {
  if (rows.length === 0) return <>{empty ?? <p className="text-sm text-slate-500">Nothing here yet.</p>}</>;
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead><tr className="border-b border-ink-700 text-xs text-slate-500">
          {columns.map((c) => <th key={c.header} className={`px-3 py-2 font-medium ${c.className ?? ''}`}>{c.header}</th>)}
        </tr></thead>
        <tbody>
          {rows.map((r) => (
            <tr key={rowKey(r)} className="border-b border-ink-700/70 transition-colors last:border-0 hover:bg-ink-800/60">
              {columns.map((c) => <td key={c.header} className={`px-3 py-2.5 align-top text-slate-300 ${c.className ?? ''}`}>{c.render(r)}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function Json({ value }: { value: unknown }) {
  return <pre className="max-h-72 overflow-auto rounded-lg border border-ink-600 bg-ink-800/60 p-3 text-xs text-slate-300">{JSON.stringify(value, null, 2)}</pre>;
}

/** One-time secret display (API keys, webhook secrets, recovery codes). */
export function SecretModal({ title, secret, note, onClose }: { title: string; secret: string; note?: string; onClose: () => void }) {
  const [copied, setCopied] = useState(false);
  return (
    <Modal title={title} onClose={onClose}>
      <p className="mb-3 text-sm text-slate-400">{note ?? 'Copy this now — it will not be shown again.'}</p>
      <pre className="mb-4 whitespace-pre-wrap break-all rounded-lg border border-ink-600 bg-ink-800/60 p-3 text-xs text-brand-600">{secret}</pre>
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={() => { void navigator.clipboard?.writeText(secret); setCopied(true); }}>{copied ? 'Copied' : 'Copy'}</Button>
        <Button onClick={onClose}>Done</Button>
      </div>
    </Modal>
  );
}

export interface Scope { orgId: string; projectId: string; role: Role; base: string }

/** Wraps a module page: loads projects, offers a selector (remembered), then renders the page for the chosen project. */
export function ProjectScope({ title, subtitle, children, action }: { title: string; subtitle?: string; action?: ReactNode; children: (s: Scope) => ReactNode }) {
  const { current } = useOrg();
  const orgId = current!.id;
  const projects = useAsync(() => api<Project[]>(`/orgs/${orgId}/projects`), [orgId]);
  const KEY = `nexora.project.${orgId}`;
  const [pid, setPid] = useState<string | null>(localStorage.getItem(KEY));
  const list = projects.data ?? [];
  const chosen = useMemo(() => list.find((p) => p.id === pid)?.id ?? list[0]?.id ?? null, [list, pid]);
  useEffect(() => { if (chosen) localStorage.setItem(KEY, chosen); }, [chosen, KEY]);

  const picker = list.length > 1 ? (
    <div className="flex items-center gap-2">
      <label htmlFor="project-scope" className="text-xs text-slate-500">Project</label>
      <select id="project-scope" value={chosen ?? ''} onChange={(e) => setPid(e.target.value)} className="rounded-lg border border-ink-600 bg-ink-900 px-2.5 py-1.5 text-sm text-slate-200">
        {list.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
      </select>
    </div>
  ) : null;

  if (projects.loading) return <div className="grid place-items-center py-16"><Spinner /></div>;
  if (projects.error) return <ErrorBanner message={projects.error} onRetry={() => void projects.reload()} />;
  return (
    <div>
      <PageHeader title={title} subtitle={subtitle} action={<div className="flex items-center gap-3">{picker}{action}</div>} />
      {!chosen
        ? <EmptyState icon={<FolderClosed size={20} strokeWidth={1.5} />} title="Create a project first" body="This module works inside a project. Create one on the Projects page." />
        : <div key={chosen}>{children({ orgId, projectId: chosen, role: current!.role, base: `/orgs/${orgId}/projects/${chosen}` })}</div>}
    </div>
  );
}

export function Stat({ label, value, hint }: { label: string; value: ReactNode; hint?: string }) {
  return (
    <div className="surface surface-hover rounded-xl px-4 py-3.5">
      <p className="text-xs text-slate-500">{label}</p>
      <p className="num mt-1 text-lg font-semibold text-slate-50">{value}</p>
      {hint && <p className="text-xs text-slate-500">{hint}</p>}
    </div>
  );
}

/** Reads a themed "R G B" CSS variable off :root and returns it as an rgb() string, so chart colors follow the active theme. */
function themeColor(varName: string, alpha = 1): string {
  if (typeof window === 'undefined') return `rgb(0 0 0 / ${alpha})`;
  const triplet = getComputedStyle(document.documentElement).getPropertyValue(varName).trim() || '117 117 124';
  return `rgb(${triplet} / ${alpha})`;
}

/** Area chart over real time-series data (API/monitoring metrics). Same props as the old hand-rolled version. */
export function BarChart({ data, label, tone = 'default', height = 96 }: { data: { x: string; y: number }[]; label: string; tone?: 'default' | 'good' | 'bad'; height?: number }) {
  const max = Math.max(1, ...data.map((d) => d.y));
  const gradientId = `chart-grad-${label.replace(/\W+/g, '')}`;
  const color = themeColor(tone === 'good' ? '--status-success' : tone === 'bad' ? '--status-error' : '--text-secondary');
  const gridColor = themeColor('--border-primary');
  const tooltipBg = themeColor('--bg-surface-elevated');
  const tooltipBorder = themeColor('--border-primary');
  const tooltipShadow = themeColor('--bg-main', 0.4);
  const labelColor = themeColor('--text-secondary');
  const itemColor = themeColor('--text-primary');
  return (
    <figure>
      <figcaption className="mb-1 text-xs text-slate-500">{label} <span className="text-slate-400">(max {fmtNum(Math.round(max))})</span></figcaption>
      <div style={{ height }}>
        <ResponsiveContainer width="100%" height="100%">
          <AreaChart data={data} margin={{ top: 4, right: 4, bottom: 0, left: 4 }}>
            <defs>
              <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor={color} stopOpacity={0.22} />
                <stop offset="100%" stopColor={color} stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid vertical={false} stroke={gridColor} />
            <XAxis dataKey="x" hide />
            <YAxis hide domain={[0, max * 1.1]} />
            <RTooltip
              contentStyle={{ background: tooltipBg, border: `1px solid ${tooltipBorder}`, borderRadius: 8, fontSize: 12, boxShadow: `0 4px 10px ${tooltipShadow}` }}
              labelStyle={{ color: labelColor }} itemStyle={{ color: itemColor }} />
            <Area type="monotone" dataKey="y" name={label} stroke={color} strokeWidth={2} fill={`url(#${gradientId})`} isAnimationActive={false} />
          </AreaChart>
        </ResponsiveContainer>
      </div>
    </figure>
  );
}

export function useReload<T>(fn: () => Promise<T>, deps: unknown[]) { return useAsync(fn, deps); }

export function Section({ title, action, children, state }: { title: string; action?: ReactNode; children: ReactNode; state?: { loading: boolean; error: string | null; reload: () => void } }) {
  return (
    <Card title={title} action={action} className="mb-5">
      {state?.error ? <ErrorBanner message={state.error} onRetry={state.reload} /> : state?.loading ? <div className="py-4"><Spinner /></div> : children}
    </Card>
  );
}
