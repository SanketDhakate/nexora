import { useEffect, useId, useMemo, useState, type ReactNode, type SelectHTMLAttributes, type TextareaHTMLAttributes } from 'react';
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
const compactNumber = new Intl.NumberFormat(undefined, { notation: 'compact' });

const inputCls = 'w-full rounded-lg border border-ink-600 bg-field px-3 py-2 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60';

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
    <div role="tablist" className="module-tabs mb-5 flex flex-wrap gap-1 rounded-xl border border-ink-700 p-1.5">
      {tabs.map((t) => (
        <button key={t.id} role="tab" aria-selected={value === t.id} onClick={() => onChange(t.id)}
          className="rounded-lg border border-transparent px-3 py-2 text-sm font-medium text-slate-500 transition-colors hover:bg-ink-800 hover:text-slate-100">{t.label}</button>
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
  const KEY = `infralio.project.${orgId}`;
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
    <div className="module-panel console-stat surface min-w-0 rounded-xl px-4 py-3.5">
      <p className="text-xs text-slate-500">{label}</p>
      <p className="num mt-1 break-words text-xl font-semibold text-slate-50">{value}</p>
      {hint && <p className="text-xs text-slate-500">{hint}</p>}
    </div>
  );
}

const themeColor = (name: string, alpha = 1) => `rgb(var(${name}) / ${alpha})`;

/** Area chart over real time-series data (API/monitoring metrics). Same props as the old hand-rolled version. */
export function BarChart({ data, label, tone = 'default', height = 132 }: { data: { x: string; y: number }[]; label: string; tone?: 'default' | 'good' | 'bad'; height?: number }) {
  const max = Math.max(0, ...data.map((d) => d.y));
  const gradientId = `chart-${useId().replaceAll(':', '')}`;
  const color = themeColor(tone === 'good' ? '--status-success' : tone === 'bad' ? '--status-error' : '--accent-primary');
  const gridColor = themeColor('--border-primary');
  const tooltipBg = themeColor('--bg-surface-elevated');
  const tooltipBorder = themeColor('--border-primary');
  const tooltipShadow = themeColor('--bg-main', 0.4);
  const labelColor = themeColor('--text-secondary');
  const itemColor = themeColor('--text-primary');
  return (
    <figure className="module-panel min-w-0 rounded-xl border border-ink-700 p-3.5">
      <figcaption className="mb-3 flex flex-wrap items-center justify-between gap-x-3 gap-y-1 border-b border-ink-700 pb-2 text-sm font-semibold text-slate-100">
        <span>{label}</span>
        {data.length > 0 && <span className="num text-xs font-medium text-slate-500">Peak {fmtNum(max)}</span>}
      </figcaption>
      {data.length === 0 ? (
        <div className="grid place-items-center text-sm text-slate-500" style={{ height }}>No samples in this time range.</div>
      ) : <div style={{ height }}>
        <ResponsiveContainer width="100%" height="100%">
          <AreaChart data={data} margin={{ top: 8, right: 8, bottom: 4, left: 0 }}>
            <defs>
              <linearGradient id={gradientId} x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stopColor={color} stopOpacity={0.3} />
                <stop offset="100%" stopColor={color} stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid vertical={false} stroke={gridColor} strokeDasharray="3 4" />
            <XAxis dataKey="x" hide />
            <YAxis width={44} tickCount={4} allowDecimals={false} axisLine={false} tickLine={false}
              tickFormatter={(value) => compactNumber.format(value)}
              tick={{ fill: labelColor, fontSize: 11 }} domain={[0, Math.max(1, max * 1.1)]} />
            <RTooltip
              contentStyle={{ background: tooltipBg, border: `1px solid ${tooltipBorder}`, borderRadius: 8, fontSize: 12, boxShadow: `0 4px 10px ${tooltipShadow}` }}
              labelStyle={{ color: labelColor }} itemStyle={{ color: itemColor }} />
            <Area type="monotone" dataKey="y" name={label} stroke={color} strokeWidth={2} fill={`url(#${gradientId})`} dot={data.length === 1} isAnimationActive={false} />
          </AreaChart>
        </ResponsiveContainer>
      </div>}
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
