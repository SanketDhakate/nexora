import { api } from '../api/client';
import { atLeast, type AuditEntry } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Card, EmptyState, ErrorBanner, PageHeader, Spinner } from '../components/ui';
import { useAsync } from '../components/useAsync';

export function SettingsPage() {
  const { current } = useOrg();
  const orgId = current!.id;
  const isAdmin = atLeast(current!.role, 'ADMIN');
  const audit = useAsync(() => (isAdmin ? api<AuditEntry[]>(`/orgs/${orgId}/audit-logs?limit=100`) : Promise.resolve([])), [orgId, isAdmin]);
  return (
    <>
      <PageHeader title="Settings" subtitle="Organization details and audit log" />
      <div className="space-y-4">
        <Card title="Organization">
          <dl className="grid gap-3 text-sm sm:grid-cols-3">
            <div><dt className="text-xs text-slate-500">Name</dt><dd>{current!.name}</dd></div>
            <div><dt className="text-xs text-slate-500">Slug</dt><dd className="font-mono">{current!.slug}</dd></div>
            <div><dt className="text-xs text-slate-500">Your role</dt><dd>{current!.role}</dd></div>
            <div className="sm:col-span-3"><dt className="text-xs text-slate-500">Organization id</dt><dd className="font-mono text-xs">{orgId}</dd></div>
          </dl>
        </Card>
        <Card title="Audit log">
          {!isAdmin ? <p className="text-sm text-slate-400">Only admins and owners can view the audit log.</p>
            : audit.loading && !audit.data ? <Spinner />
            : audit.error ? <ErrorBanner message={audit.error} onRetry={audit.reload} />
            : audit.data && audit.data.length === 0 ? <EmptyState title="No events" body="Security-relevant actions will appear here." />
            : <div className="overflow-x-auto"><table className="w-full text-sm">
                <thead><tr className="text-left text-xs text-slate-500"><th className="pb-2">When</th><th className="pb-2">Action</th><th className="pb-2">Target</th><th className="pb-2">IP</th></tr></thead>
                <tbody className="divide-y divide-ink-700">{audit.data?.map((a) => (
                  <tr key={a.id}><td className="whitespace-nowrap py-2 text-xs text-slate-400">{new Date(a.createdAt).toLocaleString()}</td>
                    <td className="py-2 font-mono text-xs">{a.action}</td><td className="py-2 text-xs text-slate-400">{a.targetType ?? '—'}</td><td className="py-2 text-xs text-slate-500">{a.ipAddress ?? '—'}</td></tr>))}</tbody>
              </table></div>}
        </Card>
      </div>
    </>
  );
}
