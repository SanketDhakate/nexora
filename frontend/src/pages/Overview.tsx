import { Link } from 'react-router-dom';
import { FolderClosed, Database, Gauge, HardDrive, KeySquare, Users, Activity, Zap } from 'lucide-react';
import { api } from '../api/client';
import type { Overview } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { useAuth } from '../auth/AuthContext';
import { Badge, Card, EmptyState, ErrorBanner, IconTile, PageHeader, Skeleton } from '../components/ui';
import { useAsync } from '../components/useAsync';

const fmtBytes = (n: number) => {
  if (n < 1024) return `${n} B`;
  const u = ['KB', 'MB', 'GB', 'TB']; let i = -1; let v = n;
  do { v /= 1024; i++; } while (v >= 1024 && i < u.length - 1);
  return `${v.toFixed(1)} ${u[i]}`;
};

function Stat({ label, value, sub, icon }: { label: string; value: string; sub?: string; icon: React.ReactNode }) {
  return (
    <Card className="surface-hover">
      <div className="flex items-start justify-between">
        <p className="text-xs text-slate-400">{label}</p>
        <IconTile>{icon}</IconTile>
      </div>
      <p className="num mt-3 text-[26px] font-medium leading-none text-slate-50">{value}</p>
      {sub && <p className="mt-2 text-xs text-slate-500">{sub}</p>}
    </Card>
  );
}

function greeting() {
  const h = new Date().getHours();
  return h < 12 ? 'Good morning' : h < 18 ? 'Good afternoon' : 'Good evening';
}

export function OverviewPage() {
  const { current } = useOrg();
  const { user } = useAuth();
  const { data, error, loading, reload } = useAsync(() => api<Overview>(`/orgs/${current!.id}/overview`), [current?.id]);
  if (loading && !data) return (
    <div>
      <Skeleton className="mb-1 h-4 w-32" />
      <Skeleton className="mb-7 mt-2 h-8 w-64" />
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {Array.from({ length: 8 }).map((_, i) => <Skeleton key={i} className="h-[110px] rounded-xl" />)}
      </div>
    </div>
  );
  if (error) return <ErrorBanner message={error} onRetry={reload} />;
  if (!data) return null;
  const quotaPct = data.storageQuotaBytes ? Math.min(100, (data.storageBytes / data.storageQuotaBytes) * 100) : 0;
  const firstName = user?.displayName?.split(' ')[0];
  return (
    <>
      <p className="mb-1 text-sm text-slate-500">{greeting()}{firstName ? `, ${firstName}` : ''}</p>
      <PageHeader title={current!.name} subtitle={`${data.plan} plan · overview`} gradient />
      {data.projects === 0 && (
        <div className="mb-6"><EmptyState icon={<FolderClosed size={20} strokeWidth={1.5} />} title="Create your first project" body="Projects hold environments, API keys and (soon) databases, storage and deployments."
          action={<Link to="/projects" className="rounded-lg bg-brand-500 px-3.5 py-2 text-sm font-medium text-white shadow-[inset_0_1px_0_rgba(255,255,255,0.16)] hover:bg-brand-600">Go to projects</Link>} /></div>
      )}
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Stat icon={<FolderClosed size={16} strokeWidth={1.5} />} label="Projects" value={`${data.projects}`} sub={`of ${data.projectQuota} on this plan`} />
        <Stat icon={<Database size={16} strokeWidth={1.5} />} label="Database connections" value={`${data.databaseConnections}`} />
        <Stat icon={<Zap size={16} strokeWidth={1.5} />} label="API requests (month)" value={data.apiRequestsThisPeriod.toLocaleString()} sub="gateway ships in Phase 3" />
        <Stat icon={<Gauge size={16} strokeWidth={1.5} />} label="Cache hit rate" value={data.cacheHitRate === null ? '—' : `${(data.cacheHitRate * 100).toFixed(1)}%`} sub={data.cacheHitRate === null ? 'no cache traffic yet' : undefined} />
        <Stat icon={<HardDrive size={16} strokeWidth={1.5} />} label="Storage" value={fmtBytes(data.storageBytes)} sub={`${quotaPct.toFixed(0)}% of ${fmtBytes(data.storageQuotaBytes)}`} />
        <Stat icon={<KeySquare size={16} strokeWidth={1.5} />} label="Active API keys" value={`${data.apiKeys}`} />
        <Stat icon={<Users size={16} strokeWidth={1.5} />} label="Team members" value={`${data.members}`} />
        <Stat icon={<Activity size={16} strokeWidth={1.5} />} label="Health" value="API up" sub="control plane reachable" />
      </div>
      <div className="mt-6 grid gap-4 lg:grid-cols-2">
        <Card title="Recent deployments">
          {data.recentDeployments.length === 0 ? <p className="text-sm text-slate-400">No deployments yet. Deployment orchestration ships in Phase 5.</p> : (
            <ul className="divide-y divide-ink-700">
              {data.recentDeployments.map((d) => (
                <li key={d.id} className="flex items-center justify-between py-2 text-sm">
                  <span>{d.projectName} <span className="text-slate-500">{d.version}</span></span>
                  <Badge tone={d.status === 'SUCCEEDED' ? 'good' : d.status === 'FAILED' ? 'bad' : 'neutral'}>{d.status}</Badge>
                </li>))}
            </ul>)}
        </Card>
        <Card title="Recent activity">
          {data.recentActivity.length === 0 ? <p className="text-sm text-slate-400">No activity yet.</p> : (
            <ul className="divide-y divide-ink-700">
              {data.recentActivity.map((a) => (
                <li key={a.id} className="flex items-center justify-between py-2 text-sm">
                  <span className="font-mono text-xs text-slate-300">{a.action}</span>
                  <time className="text-xs text-slate-500" dateTime={a.createdAt}>{new Date(a.createdAt).toLocaleString()}</time>
                </li>))}
            </ul>)}
        </Card>
      </div>
    </>
  );
}
