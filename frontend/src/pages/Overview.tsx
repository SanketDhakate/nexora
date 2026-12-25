import { Link } from 'react-router-dom';
import { FolderClosed, Database, Gauge, HardDrive, KeySquare, Users, Activity, Zap, Rocket, ArrowUpRight } from 'lucide-react';
import { api } from '../api/client';
import { atLeast, type Overview } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Badge, Card, ErrorBanner, IconTile, Skeleton } from '../components/ui';
import { useAsync } from '../components/useAsync';

const fmtBytes = (n: number) => {
  if (n < 1024) return `${n} B`;
  const u = ['KB', 'MB', 'GB', 'TB']; let i = -1; let v = n;
  do { v /= 1024; i++; } while (v >= 1024 && i < u.length - 1);
  return `${v.toFixed(1)} ${u[i]}`;
};

function Stat({ label, value, sub, icon }: { label: string; value: string; sub?: string; icon: React.ReactNode }) {
  return (
    <Card className="overview-stat">
      <div className="flex items-start justify-between gap-2">
        <p className="text-sm font-medium text-slate-200">{label}</p>
        <IconTile className="size-8 border-transparent bg-brand-100 text-brand-500">{icon}</IconTile>
      </div>
      <p className="num mt-3 text-[26px] font-medium leading-none text-slate-50">{value}</p>
      {sub && <p className="mt-2 text-xs text-slate-200">{sub}</p>}
    </Card>
  );
}

const shortcuts = [
  { to: '/databases', label: 'Databases', Icon: Database },
  { to: '/api-management', label: 'API management', Icon: KeySquare },
  { to: '/monitoring', label: 'Monitoring', Icon: Activity },
];

export function OverviewPage() {
  const { current } = useOrg();
  const { data, error, loading, reload } = useAsync(() => api<Overview>(`/orgs/${current!.id}/overview`), [current?.id]);
  if (loading && !data) return (
    <div>
      <Skeleton className="mb-6 h-52 rounded-2xl" />
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        {Array.from({ length: 8 }).map((_, i) => <Skeleton key={i} className="h-[110px] rounded-xl" />)}
      </div>
    </div>
  );
  if (error) return <ErrorBanner message={error} onRetry={reload} />;
  if (!data) return null;
  const quotaPct = data.storageQuotaBytes ? Math.min(100, (data.storageBytes / data.storageQuotaBytes) * 100) : 0;
  const needsProject = data.projects === 0 && atLeast(current?.role, 'DEVELOPER');
  const plan = data.plan === 'SELF_HOSTED' ? 'Self-hosted' : data.plan.charAt(0) + data.plan.slice(1).toLowerCase();
  return (
    <>
      <section className="overview-panel overview-hero mb-7 rounded-[22px] p-5 sm:p-7">
        <div className="overview-intro grid gap-5">
          <div className="min-w-0 self-center">
            <div className="overview-heading flex flex-wrap items-center gap-x-3 gap-y-1.5">
              <p className="overview-label text-sm font-medium text-brand-500">Workspace overview</p>
              <Badge>{plan} plan</Badge>
            </div>
            <h1 className="overview-title mt-3 break-words text-[2rem] font-semibold leading-[1.07] tracking-[-0.045em] text-slate-50 sm:text-[2.8rem]">{current?.name}</h1>
            <p className="mt-2.5 max-w-lg text-base text-slate-200">{needsProject
              ? 'Create a project to set up environments, issue API keys, and connect your infrastructure.'
              : 'Review usage, recent deployments, and activity across your projects.'}</p>
            <Link to={needsProject ? '/projects?create=1' : '/projects'} className="overview-action mt-4 inline-flex min-h-10 items-center gap-2 rounded-lg bg-btn-bg px-4 py-2 text-sm font-semibold text-btn-text hover:bg-btn-hover">
              <FolderClosed size={16} className="shrink-0" aria-hidden="true" />{needsProject ? 'Create your first project' : 'View projects'}
            </Link>
          </div>
          <nav aria-label="Workspace shortcuts" className="overview-shortcuts min-w-0 rounded-2xl border border-ink-700 p-2">
            <p className="overview-shortcuts-title px-2.5 pb-1 pt-1.5 text-xs font-semibold text-slate-200">Quick links</p>
            <div className="overview-links grid gap-0.5">
              {shortcuts.map(({ to, label, Icon }) => (
                <Link key={to} to={to} className="flex min-h-10 min-w-0 items-center gap-2.5 rounded-lg px-2 py-1 text-sm font-medium text-slate-100 hover:bg-ink-800 hover:text-brand-500">
                  <IconTile className="size-7 rounded-md border-transparent bg-brand-100 text-brand-500"><Icon size={15} strokeWidth={1.75} aria-hidden="true" /></IconTile>
                  {label}
                  <ArrowUpRight size={14} className="overview-link-arrow" aria-hidden="true" />
                </Link>
              ))}
            </div>
          </nav>
        </div>
      </section>
      <h2 className="mb-3 text-lg font-semibold tracking-tight text-slate-50">Workspace metrics</h2>
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Stat icon={<FolderClosed size={16} strokeWidth={1.5} />} label="Projects" value={`${data.projects}`} sub={`of ${data.projectQuota} on this plan`} />
        <Stat icon={<Database size={16} strokeWidth={1.5} />} label="Database connections" value={`${data.databaseConnections}`} />
        <Stat icon={<Zap size={16} strokeWidth={1.5} />} label="API requests" value={data.apiRequestsThisPeriod.toLocaleString()} sub="This month" />
        <Stat icon={<Gauge size={16} strokeWidth={1.5} />} label="Cache hit rate" value={data.cacheHitRate === null ? '—' : `${(data.cacheHitRate * 100).toFixed(1)}%`} sub={data.cacheHitRate === null ? 'No cache traffic yet' : undefined} />
        <Stat icon={<HardDrive size={16} strokeWidth={1.5} />} label="Storage" value={fmtBytes(data.storageBytes)} sub={`${quotaPct.toFixed(0)}% of ${fmtBytes(data.storageQuotaBytes)}`} />
        <Stat icon={<KeySquare size={16} strokeWidth={1.5} />} label="Active API keys" value={`${data.apiKeys}`} />
        <Stat icon={<Users size={16} strokeWidth={1.5} />} label="Team members" value={`${data.members}`} />
        <Stat icon={<Activity size={16} strokeWidth={1.5} />} label="Console API" value="Reachable" />
      </div>
      <div className="mt-7 grid gap-4 lg:grid-cols-2">
        <Card title="Recent deployments" action={<Link to="/deployments" className="text-sm font-medium text-brand-500 hover:underline">Deployments</Link>}>
          {data.recentDeployments.length === 0 ? (
            <div className="flex items-center gap-3 py-2">
              <IconTile><Rocket size={17} aria-hidden="true" /></IconTile>
              <p className="text-sm text-slate-200">Deployment activity will appear here after your first deployment.</p>
            </div>
          ) : (
            <ul className="divide-y divide-ink-700">
              {data.recentDeployments.map((d) => (
                <li key={d.id} className="flex items-center justify-between py-2 text-sm">
                  <span>{d.projectName} <span className="text-slate-500">{d.version}</span></span>
                  <Badge tone={d.status === 'SUCCEEDED' ? 'good' : d.status === 'FAILED' ? 'bad' : 'neutral'}>{d.status.replaceAll('_', ' ').toLowerCase()}</Badge>
                </li>))}
            </ul>)}
        </Card>
        <Card title="Recent activity">
          {data.recentActivity.length === 0 ? (
            <div className="flex items-center gap-3 py-2">
              <IconTile><Activity size={17} aria-hidden="true" /></IconTile>
              <p className="text-sm text-slate-200">No workspace activity yet.</p>
            </div>
          ) : (
            <ul className="divide-y divide-ink-700">
              {data.recentActivity.map((a) => (
                <li key={a.id} className="flex flex-wrap items-center justify-between gap-1 py-2.5 text-sm">
                  <span className="break-all font-mono text-xs text-slate-100">{a.action}</span>
                  <time className="text-xs text-slate-200" dateTime={a.createdAt}>{new Date(a.createdAt).toLocaleString()}</time>
                </li>))}
            </ul>)}
        </Card>
      </div>
    </>
  );
}
