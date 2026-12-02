import { useState } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, ErrorBanner, PageHeader } from '../components/ui';
import { Section, Table, fmtBytes, fmtDate, fmtNum } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface Overview { plan: string; deploymentMode: string; paymentsConfigured: boolean; limits: { projects: number | null; apiRequests: number | null; storageBytes: number | null }; usage: { projects: number; apiRequests: number; storageBytes: number }; upcomingInvoice: { description: string; amountCents: number }[] }
interface PlanInfo { plan: string; priceCents: number; projects: number; apiRequests: number; storageBytes: number; contactSales: boolean }
interface Invoice { id: string; periodStart: string; periodEnd: string; plan: string; amountCents: number; lineItems: { description: string; amountCents: number }[]; status: string }
const usd = (c: number) => `$${(c / 100).toFixed(2)}`;

function Meter({ label, used, limit, fmt }: { label: string; used: number; limit: number | null; fmt: (n: number) => string }) {
  const pct = limit ? Math.min(100, (used / limit) * 100) : 0;
  return (
    <div><div className="mb-1 flex justify-between text-xs text-slate-400"><span>{label}</span><span>{fmt(used)} / {limit === null ? 'unlimited' : fmt(limit)}</span></div>
      <div className="h-2 overflow-hidden rounded-full bg-ink-700" role="progressbar" aria-label={label} aria-valuenow={Math.round(pct)} aria-valuemin={0} aria-valuemax={100}><div className={`h-full ${pct > 90 ? 'bg-bad' : 'bg-brand-500'}`} style={{ width: `${limit === null ? 0 : pct}%` }} /></div></div>
  );
}

export function BillingPage() {
  const { current } = useOrg(); const orgId = current!.id; const role = current!.role;
  const ov = useAsync(() => api<Overview>(`/orgs/${orgId}/billing`), [orgId]);
  const plans = useAsync(() => api<PlanInfo[]>('/billing/plans'), []);
  const inv = useAsync(() => (atLeast(role, 'ADMIN') ? api<Invoice[]>(`/orgs/${orgId}/billing/invoices`) : Promise.resolve([])), [orgId, role]);
  const [err, setErr] = useState<string | null>(null); const [busy, setBusy] = useState<string | null>(null);
  const change = async (plan: string) => {
    setBusy(plan); setErr(null);
    try { const r = await api<{ checkoutUrl?: string }>(`/orgs/${orgId}/billing/plan`, { method: 'PUT', body: { plan } }); if (r.checkoutUrl) window.location.assign(r.checkoutUrl); else await ov.reload(); }
    catch (e) { setErr(errMsg(e)); } finally { setBusy(null); }
  };
  return (
    <div>
      <PageHeader title="Billing" subtitle="Plan, usage against quota, and invoices." />
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="Current plan" state={ov}>
        {ov.data && <div className="space-y-4">
          <p className="text-sm text-slate-300"><Badge tone="good">{ov.data.plan}</Badge> {ov.data.deploymentMode === 'self-hosted' ? 'Self-hosted installs have no plan limits.' : ''}</p>
          <div className="grid gap-4 md:grid-cols-3"><Meter label="Projects" used={ov.data.usage.projects} limit={ov.data.limits.projects} fmt={fmtNum} /><Meter label="API requests this month" used={ov.data.usage.apiRequests} limit={ov.data.limits.apiRequests} fmt={fmtNum} /><Meter label="Storage" used={ov.data.usage.storageBytes} limit={ov.data.limits.storageBytes} fmt={fmtBytes} /></div>
          <div><p className="mb-1 text-xs font-medium text-slate-400">Upcoming invoice (estimate)</p><Table rows={ov.data.upcomingInvoice} rowKey={(l) => l.description} columns={[{ header: 'Item', render: (l) => l.description }, { header: 'Amount', render: (l) => usd(l.amountCents) }]} /></div>
        </div>}
      </Section>
      {ov.data?.deploymentMode !== 'self-hosted' && (
        <Section title="Plans" state={plans}>
          <div className="grid gap-3 md:grid-cols-3">
            {(plans.data ?? []).map((p) => (
              <div key={p.plan} className={`rounded-xl border p-4 ${ov.data?.plan === p.plan ? 'border-brand-500' : 'border-ink-700'}`}>
                <p className="font-semibold text-slate-100">{p.plan}</p><p className="text-2xl font-semibold text-slate-50">{p.contactSales ? 'Custom' : usd(p.priceCents)}<span className="text-xs text-slate-500">{p.contactSales ? '' : '/mo'}</span></p>
                <ul className="my-3 space-y-1 text-xs text-slate-400"><li>{fmtNum(p.projects)} projects</li><li>{fmtNum(p.apiRequests)} requests/mo</li><li>{fmtBytes(p.storageBytes)} storage</li></ul>
                {ov.data?.plan === p.plan ? <Badge>current</Badge> : role === 'OWNER' ? <Button variant="secondary" loading={busy === p.plan} onClick={() => void change(p.plan)}>{p.contactSales ? 'Contact sales' : 'Switch'}</Button> : <p className="text-xs text-slate-500">Owner can change plans</p>}
              </div>
            ))}
          </div>
          {ov.data && !ov.data.paymentsConfigured && <p className="mt-3 text-xs text-warn">No payment provider is configured on this installation, so paid plans cannot be activated yet.</p>}
        </Section>
      )}
      {atLeast(role, 'ADMIN') && <Section title="Invoices" state={inv}>
        <Table rows={inv.data ?? []} rowKey={(i) => i.id} empty={<p className="text-sm text-slate-500">Invoices are generated on the 1st of each month.</p>}
          columns={[{ header: 'Period', render: (i) => `${fmtDate(i.periodStart).split(',')[0]} – ${fmtDate(i.periodEnd).split(',')[0]}` }, { header: 'Plan', render: (i) => i.plan }, { header: 'Items', render: (i) => <span className="text-xs">{i.lineItems.map((l) => `${l.description}: ${usd(l.amountCents)}`).join(' · ')}</span> }, { header: 'Total', render: (i) => <strong>{usd(i.amountCents)}</strong> }, { header: 'Status', render: (i) => <Badge tone={i.status === 'PAID' ? 'good' : 'warn'}>{i.status}</Badge> }]} />
      </Section>}
    </div>
  );
}
