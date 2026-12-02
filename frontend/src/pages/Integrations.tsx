import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, Card, ConfirmDialog, ErrorBanner, Field, PageHeader } from '../components/ui';
import { Section, Select, Table } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface Integration { id: string; provider: string; displayName: string; config: { baseUrl: string; repo: string; workflow: string; ref: string }; createdAt: string }

export function IntegrationsPage() {
  const { current } = useOrg(); const orgId = current!.id; const canWrite = atLeast(current!.role, 'ADMIN');
  const q = useAsync(() => (atLeast(current!.role, 'DEVELOPER') ? api<Integration[]>(`/orgs/${orgId}/integrations`) : Promise.resolve([])), [orgId]);
  const [f, setF] = useState({ provider: 'GITHUB', displayName: '', token: '', repo: '', workflow: 'deploy.yml', ref: 'main', baseUrl: '' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [note, setNote] = useState<string | null>(null);
  const [del, setDel] = useState<Integration | null>(null); const [repos, setRepos] = useState<{ id: string; list: string[] } | null>(null);
  const add = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`/orgs/${orgId}/integrations`, { method: 'POST', body: { ...f, baseUrl: f.baseUrl || null } }); setF({ ...f, displayName: '', token: '', repo: '' }); await q.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const test = async (i: Integration) => { setErr(null); setNote(null); try { const r = await api<{ ok: boolean; error?: string }>(`/orgs/${orgId}/integrations/${i.id}/test`, { method: 'POST' }); setNote(r.ok ? `${i.displayName}: token can access ${i.config.repo}` : `${i.displayName}: ${r.error ?? 'failed'}`); } catch (x) { setErr(errMsg(x)); } };
  const list = async (i: Integration) => { setErr(null); try { setRepos({ id: i.id, list: await api<string[]>(`/orgs/${orgId}/integrations/${i.id}/repos`) }); } catch (x) { setErr(errMsg(x)); } };
  const remove = async () => { if (!del) return; try { await api(`/orgs/${orgId}/integrations/${del.id}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <div>
      <PageHeader title="Integrations" subtitle="Connect GitHub or GitLab so deployments can dispatch your CI pipeline." />
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}{note && <p className="mb-3 text-sm text-good">{note}</p>}
      <Section title="Connections" state={q}>
        <Table rows={q.data ?? []} rowKey={(i) => i.id} empty={<p className="text-sm text-slate-500">No integrations.</p>}
          columns={[{ header: 'Name', render: (i) => i.displayName }, { header: 'Provider', render: (i) => <Badge>{i.provider}</Badge> }, { header: 'Repository', render: (i) => <span className="text-xs">{i.config.repo} · {i.config.workflow} @ {i.config.ref}</span> },
            { header: '', className: 'text-right', render: (i) => <span className="flex justify-end gap-1"><Button variant="secondary" onClick={() => void test(i)}>Test</Button><Button variant="ghost" onClick={() => void list(i)}>Repos</Button>{canWrite && <Button variant="ghost" onClick={() => setDel(i)}>Delete</Button>}</span> }]} />
        {repos && <div className="mt-4 rounded-xl border border-ink-700 p-3"><p className="mb-1 text-xs text-slate-400">Repositories visible to this token</p><ul className="max-h-40 overflow-auto text-xs text-slate-300">{repos.list.map((r) => <li key={r}>{r}</li>)}</ul></div>}
      </Section>
      {canWrite && <Card title="Add connection"><form onSubmit={add} className="space-y-3">
        <div className="grid gap-3 md:grid-cols-3"><Select label="Provider" value={f.provider} onChange={(e) => setF({ ...f, provider: e.target.value })}><option>GITHUB</option><option>GITLAB</option></Select><Field label="Display name" value={f.displayName} onChange={(e) => setF({ ...f, displayName: e.target.value })} required /><Field label="Access token" type="password" value={f.token} onChange={(e) => setF({ ...f, token: e.target.value })} autoComplete="off" required hint={f.provider === 'GITHUB' ? 'Needs Actions: write on the repo' : 'Needs api scope'} /></div>
        <div className="grid gap-3 md:grid-cols-4"><Field label={f.provider === 'GITHUB' ? 'Repository (owner/name)' : 'Project id or path'} value={f.repo} onChange={(e) => setF({ ...f, repo: e.target.value })} required />{f.provider === 'GITHUB' && <Field label="Workflow file" value={f.workflow} onChange={(e) => setF({ ...f, workflow: e.target.value })} hint="Must have workflow_dispatch" />}<Field label="Default ref" value={f.ref} onChange={(e) => setF({ ...f, ref: e.target.value })} />{f.provider === 'GITLAB' && <Field label="GitLab URL (self-managed)" value={f.baseUrl} onChange={(e) => setF({ ...f, baseUrl: e.target.value })} placeholder="https://gitlab.com" />}</div>
        <Button type="submit" loading={busy}>Connect</Button></form></Card>}
      {del && <ConfirmDialog title="Delete integration" message={`Delete "${del.displayName}"? Deployments using it will no longer dispatch.`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </div>
  );
}
