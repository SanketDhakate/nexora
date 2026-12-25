import { useState, type FormEvent } from 'react';
import { GitBranch, Layers, Link2, Rocket } from 'lucide-react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field, Modal } from '../components/ui';
import { SecretModal, ProjectScope, Section, Table, Tabs, fmtDate, type Scope } from '../components/kit';
import { ChoiceField } from '../components/ChoiceMenu';
import { errMsg, useAsync } from '../components/useAsync';

interface Env { id: string; name: string; kind: string }
interface Dep { id: string; environmentId: string | null; environmentName: string | null; version: string; commitSha: string | null; ref: string | null; status: string; rollbackOf: string | null; startedAt: string | null; finishedAt: string | null; createdAt: string; log?: string }
interface Integration { id: string; provider: string; displayName: string }
interface Domain { id: string; hostname: string; verified: boolean; sslStatus: string; verificationToken: string; environmentId: string | null }
const tone = (s: string) => (s === 'SUCCEEDED' ? 'good' : s === 'FAILED' ? 'bad' : s === 'ROLLED_BACK' ? 'neutral' : 'warn') as 'good' | 'bad' | 'neutral' | 'warn';

export function DeploymentsPage() {
  const [tab, setTab] = useState('deployments');
  return (
    <ProjectScope title="Deployments" subtitle="Dispatch builds to your CI, track status, roll back, and manage custom domains.">
      {(s) => (<><Tabs tabs={[{ id: 'deployments', label: 'Deployments' }, { id: 'domains', label: 'Domains' }]} value={tab} onChange={setTab} />{tab === 'deployments' ? <Deploys s={s} /> : <Domains s={s} />}</>)}
    </ProjectScope>
  );
}

function Deploys({ s }: { s: Scope }) {
  const q = useAsync(() => api<Dep[]>(`${s.base}/deployments`), [s.base]);
  const envs = useAsync(() => api<Env[]>(`${s.base}/environments`), [s.base]);
  const ints = useAsync(() => (atLeast(s.role, 'DEVELOPER') ? api<Integration[]>(`/orgs/${s.orgId}/integrations`) : Promise.resolve([])), [s.orgId]);
  const [open, setOpen] = useState(false); const [detail, setDetail] = useState<Dep | null>(null);
  const [rb, setRb] = useState<Dep | null>(null); const [cb, setCb] = useState<string | null>(null); const [err, setErr] = useState<string | null>(null);
  const canDeploy = atLeast(s.role, 'DEVELOPER');

  const view = async (d: Dep) => { try { setDetail(await api<Dep>(`${s.base}/deployments/${d.id}`)); } catch (e) { setErr(errMsg(e)); } };
  const rollback = async () => { if (!rb) return; try { const r = await api<{ callbackUrl?: string }>(`${s.base}/deployments/${rb.id}/rollback`, { method: 'POST' }); setRb(null); if (r.callbackUrl) setCb(r.callbackUrl); await q.reload(); } catch (e) { setErr(errMsg(e)); setRb(null); } };

  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="History" state={q} action={canDeploy && <span className="flex gap-2"><Button variant="secondary" onClick={() => void q.reload()}>Refresh</Button><Button onClick={() => setOpen(true)}>New deployment</Button></span>}>
        <Table rows={q.data ?? []} rowKey={(d) => d.id} empty={<EmptyState title="No deployments yet" body="Create a deployment to dispatch your GitHub Actions workflow or GitLab pipeline, or to get a callback URL for any other CI." />}
          columns={[{ header: 'Version', render: (d) => <button className="text-brand-600 hover:underline" onClick={() => void view(d)}>{d.version}</button> }, { header: 'Environment', render: (d) => d.environmentName ?? '—' },
            { header: 'Commit', render: (d) => <code className="text-xs">{d.commitSha?.slice(0, 8) ?? '—'}</code> }, { header: 'Status', render: (d) => <span className="flex gap-1"><Badge tone={tone(d.status)}>{d.status}</Badge>{d.rollbackOf && <Badge>rollback</Badge>}</span> },
            { header: 'Started', render: (d) => fmtDate(d.startedAt ?? d.createdAt) }, { header: '', className: 'text-right', render: (d) => atLeast(s.role, 'ADMIN') && (d.status === 'SUCCEEDED' || d.status === 'ROLLED_BACK') && <Button variant="ghost" onClick={() => setRb(d)}>Redeploy this</Button> }]} />
      </Section>
      {detail && <Card title={`Deployment ${detail.version}`} className="mb-5" action={<Button variant="ghost" onClick={() => setDetail(null)}>Close</Button>}><pre className="max-h-72 overflow-auto rounded-xl border border-ink-700 bg-ink-900 p-3 text-xs text-slate-300">{detail.log || 'No log output reported yet.'}</pre></Card>}
      {open && <NewDeploy s={s} envs={envs.data ?? []} ints={ints.data ?? []} onClose={() => setOpen(false)} onDone={async (url) => { setOpen(false); if (url) setCb(url); await q.reload(); }} />}
      {cb && <SecretModal title="Status callback URL" secret={cb} note={'No CI integration is attached, so report progress yourself: POST {"status":"SUCCEEDED" | "FAILED" | "RUNNING","log":"…"} to this URL. It is shown once.'} onClose={() => setCb(null)} />}
      {rb && <ConfirmDialog title="Redeploy version" message={`Dispatch ${rb.version} again${rb.environmentName ? ` to ${rb.environmentName}` : ''}? Production environments require Admin.`} confirmLabel="Redeploy" onConfirm={() => void rollback()} onCancel={() => setRb(null)} />}
    </>
  );
}

function NewDeploy({ s, envs, ints, onClose, onDone }: { s: Scope; envs: Env[]; ints: Integration[]; onClose: () => void; onDone: (callbackUrl?: string) => Promise<void> }) {
  const [f, setF] = useState({ version: '', environmentId: envs[0]?.id ?? '', integrationId: '', commitSha: '', ref: '' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    try { const r = await api<{ callbackUrl?: string }>(`${s.base}/deployments`, { method: 'POST', body: { version: f.version, environmentId: f.environmentId || null, integrationId: f.integrationId || null, commitSha: f.commitSha || null, ref: f.ref || null } }); await onDone(r.callbackUrl); }
    catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  return (
    <Modal title="New deployment" description="Choose a target and how Infralio should receive deployment status." className="console-dialog-indigo-edge" onClose={onClose}>
      <form onSubmit={submit} className="space-y-4">
        <Field label="Version" value={f.version} onChange={(e) => setF({ ...f, version: e.target.value })} placeholder="1.4.2" required />
        <ChoiceField label="Environment" value={f.environmentId} onChange={(environmentId) => setF({ ...f, environmentId })} choices={[
          { value: '', label: 'No environment' },
          ...envs.map((env) => ({ value: env.id, label: env.name, icon: <Layers size={16} />,
            description: env.kind === 'PRODUCTION' ? 'Production · Admin required' : env.kind.toLowerCase() })),
        ]} />
        <ChoiceField label="CI integration" value={f.integrationId} onChange={(integrationId) => setF({ ...f, integrationId })} choices={[
          { value: '', label: 'Status callback URL', description: 'Report status from your own CI system', icon: <Link2 size={16} /> },
          ...ints.map((integration) => ({ value: integration.id, label: integration.displayName, description: integration.provider, icon: <GitBranch size={16} /> })),
        ]} />
        <fieldset className="rounded-xl border border-ink-700 p-3">
          <legend className="px-1.5 text-xs font-semibold text-slate-200">Source reference (optional)</legend>
          <div className="grid gap-3 sm:grid-cols-2"><Field label="Commit SHA" value={f.commitSha} onChange={(e) => setF({ ...f, commitSha: e.target.value })} /><Field label="Git ref" value={f.ref} onChange={(e) => setF({ ...f, ref: e.target.value })} placeholder="main" /></div>
        </fieldset>
        {err && <ErrorBanner message={err} />}
        <div className="flex justify-end gap-2 border-t border-ink-700 pt-4"><Button type="button" variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" loading={busy}>{!busy && <Rocket size={16} aria-hidden="true" />} Deploy</Button></div>
      </form>
    </Modal>
  );
}

function Domains({ s }: { s: Scope }) {
  const q = useAsync(() => api<Domain[]>(`${s.base}/domains`), [s.base]);
  const [host, setHost] = useState(''); const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [note, setNote] = useState<string | null>(null);
  const [del, setDel] = useState<Domain | null>(null); const canWrite = atLeast(s.role, 'ADMIN');
  const add = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`${s.base}/domains`, { method: 'POST', body: { hostname: host } }); setHost(''); await q.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const verify = async (d: Domain) => { setErr(null); setNote(null); try { const r = await api<{ verified: boolean; expectedRecord: string }>(`${s.base}/domains/${d.id}/verify`, { method: 'POST' }); setNote(r.verified ? `${d.hostname} verified.` : `Not verified yet. Expected DNS record: ${r.expectedRecord}`); await q.reload(); } catch (x) { setErr(errMsg(x)); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/domains/${del.id}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}{note && <p className="mb-3 text-sm text-warn">{note}</p>}
      <Section title="Custom domains" state={q}>
        <p className="mb-3 text-xs text-slate-500">Prove ownership by adding a DNS TXT record at <code>_infralio-verify.&lt;hostname&gt;</code> containing the token, then press Verify. TLS certificates are issued by your ingress / cert-manager once the hostname points at it.</p>
        <Table rows={q.data ?? []} rowKey={(d) => d.id} empty={<p className="text-sm text-slate-500">No domains.</p>}
          columns={[{ header: 'Hostname', render: (d) => d.hostname }, { header: 'Ownership', render: (d) => <Badge tone={d.verified ? 'good' : 'warn'}>{d.verified ? 'verified' : 'pending'}</Badge> },
            { header: 'TXT value', render: (d) => d.verified ? '' : <code className="break-all text-xs">{d.verificationToken}</code> }, { header: '', className: 'text-right', render: (d) => canWrite && <span className="flex justify-end gap-1">{!d.verified && <Button variant="secondary" onClick={() => void verify(d)}>Verify</Button>}<Button variant="ghost" onClick={() => setDel(d)}>Remove</Button></span> }]} />
      </Section>
      {canWrite && <Card title="Add domain"><form onSubmit={add} className="grid gap-3 md:grid-cols-3 md:items-end"><Field label="Hostname" value={host} onChange={(e) => setHost(e.target.value)} placeholder="app.example.com" required /><Button type="submit" loading={busy}>Add</Button></form></Card>}
      {del && <ConfirmDialog title="Remove domain" message={`Remove ${del.hostname}?`} confirmLabel="Remove" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}
