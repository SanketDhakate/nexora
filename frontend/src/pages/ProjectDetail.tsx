import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../api/client';
import { API_KEY_SCOPES, atLeast, type ApiKey, type ApiKeyCreated, type Project } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field, Modal, PageHeader, Spinner } from '../components/ui';
import { errMsg, useAsync } from '../components/useAsync';

export function ProjectDetailPage() {
  const { projectId } = useParams();
  const { current } = useOrg();
  const orgId = current!.id; const role = current!.role;
  const nav = useNavigate();
  const project = useAsync(() => api<Project>(`/orgs/${orgId}/projects/${projectId}`), [orgId, projectId]);
  const keys = useAsync(() => (atLeast(role, 'DEVELOPER') ? api<ApiKey[]>(`/orgs/${orgId}/projects/${projectId}/api-keys`) : Promise.resolve([])), [orgId, projectId, role]);

  const [showKey, setShowKey] = useState(false); const [keyName, setKeyName] = useState('');
  const [scopes, setScopes] = useState<string[]>(['database:read']); const [created, setCreated] = useState<ApiKeyCreated | null>(null);
  const [toRevoke, setToRevoke] = useState<ApiKey | null>(null); const [confirmDelete, setConfirmDelete] = useState(false);
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);

  const createKey = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    try {
      setCreated(await api<ApiKeyCreated>(`/orgs/${orgId}/projects/${projectId}/api-keys`, { method: 'POST', body: { name: keyName, scopes } }));
      setShowKey(false); setKeyName(''); setScopes(['database:read']); await keys.reload();
    } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  const revoke = async () => {
    if (!toRevoke) return; setBusy(true);
    try { await api(`/orgs/${orgId}/projects/${projectId}/api-keys/${toRevoke.id}`, { method: 'DELETE' }); setToRevoke(null); await keys.reload(); }
    catch (x) { setErr(errMsg(x)); setToRevoke(null); } finally { setBusy(false); }
  };
  const del = async () => {
    setBusy(true);
    try { await api(`/orgs/${orgId}/projects/${projectId}`, { method: 'DELETE' }); nav('/projects'); }
    catch (x) { setErr(errMsg(x)); setConfirmDelete(false); } finally { setBusy(false); }
  };

  if (project.loading && !project.data) return <div className="grid place-items-center py-24"><Spinner /></div>;
  if (project.error || !project.data) return <ErrorBanner message={project.error ?? 'Project not found'} onRetry={project.reload} />;
  const p = project.data;

  return (
    <>
      <p className="mb-2 text-sm"><Link to="/projects" className="text-brand-400 hover:underline">← Projects</Link></p>
      <PageHeader title={p.name} subtitle={p.description ?? undefined}
        action={atLeast(role, 'ADMIN') ? <Button variant="danger" onClick={() => setConfirmDelete(true)}>Delete project</Button> : undefined} />
      {err && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <div className="grid gap-4 lg:grid-cols-3">
        <Card title="Environments" className="lg:col-span-1">
          <ul className="space-y-2">{p.environments.map((e) => (
            <li key={e.id} className="flex items-center justify-between text-sm"><span>{e.name}</span><Badge tone={e.kind === 'PRODUCTION' ? 'warn' : 'neutral'}>{e.kind}</Badge></li>))}</ul>
          <p className="mt-4 font-mono text-xs text-slate-500">project id: {p.id}</p>
        </Card>
        <Card title="API keys" className="lg:col-span-2" action={atLeast(role, 'ADMIN') ? <Button onClick={() => setShowKey(true)}>Create key</Button> : undefined}>
          {!atLeast(role, 'DEVELOPER') ? <p className="text-sm text-slate-400">Your role cannot view API keys.</p>
            : keys.loading && !keys.data ? <Spinner />
            : keys.error ? <ErrorBanner message={keys.error} onRetry={keys.reload} />
            : keys.data && keys.data.length === 0 ? <EmptyState title="No API keys" body="Keys authenticate your SDKs and server-side apps. Never ship a key in browser or mobile code." />
            : <ul className="divide-y divide-ink-700">{keys.data?.map((k) => (
                <li key={k.id} className="flex flex-wrap items-center justify-between gap-2 py-3 text-sm">
                  <div><p className="font-medium text-slate-100">{k.name} {k.revokedAt && <Badge tone="bad">revoked</Badge>}</p>
                    <p className="font-mono text-xs text-slate-500">{k.prefix}… · {k.scopes.join(', ')}</p></div>
                  {!k.revokedAt && atLeast(role, 'ADMIN') && <Button variant="secondary" onClick={() => setToRevoke(k)}>Revoke</Button>}
                </li>))}</ul>}
        </Card>
      </div>

      {showKey && (
        <Modal title="Create API key" onClose={() => setShowKey(false)}>
          <form onSubmit={createKey} className="space-y-4">
            <Field label="Name" required value={keyName} onChange={(e) => setKeyName(e.target.value)} />
            <fieldset><legend className="mb-1 text-xs font-medium text-slate-400">Scopes</legend>
              <div className="grid grid-cols-2 gap-1">{API_KEY_SCOPES.map((s) => (
                <label key={s} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={scopes.includes(s)}
                  onChange={(e) => setScopes((cur) => e.target.checked ? [...cur, s] : cur.filter((x) => x !== s))} />{s}</label>))}</div></fieldset>
            <div className="flex justify-end gap-2"><Button type="button" variant="secondary" onClick={() => setShowKey(false)}>Cancel</Button>
              <Button type="submit" loading={busy} disabled={scopes.length === 0}>Create key</Button></div>
          </form>
        </Modal>)}
      {created && (
        <Modal title="Copy your API key" onClose={() => setCreated(null)}>
          <p className="mb-3 text-sm text-warn">This is the only time the full key is shown. Store it in a secret manager.</p>
          <code className="block break-all rounded-xl bg-ink-900 p-3 font-mono text-xs text-slate-100" data-testid="new-key">{created.secret}</code>
          <div className="mt-4 flex justify-end gap-2">
            <Button variant="secondary" onClick={() => void navigator.clipboard?.writeText(created.secret)}>Copy</Button>
            <Button onClick={() => setCreated(null)}>Done</Button></div>
        </Modal>)}
      {toRevoke && <ConfirmDialog title="Revoke API key" message={`Revoke “${toRevoke.name}”? Applications using it will stop working immediately.`} confirmLabel="Revoke" busy={busy} onConfirm={revoke} onCancel={() => setToRevoke(null)} />}
      {confirmDelete && <ConfirmDialog title="Delete project" message={`Delete “${p.name}” with its environments and API keys? This cannot be undone.`} confirmLabel="Delete project" busy={busy} onConfirm={del} onCancel={() => setConfirmDelete(false)} />}
    </>
  );
}
