import { useId, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Check, Code2, Copy, KeyRound, Layers, Rocket } from 'lucide-react';
import { api } from '../api/client';
import { API_KEY_SCOPES, atLeast, type ApiKey, type ApiKeyCreated, type Project, type Role } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field, IconTile, Modal, PageHeader, Spinner } from '../components/ui';
import { errMsg, useAsync } from '../components/useAsync';
import { FirstApiRequest } from './FirstApiRequest';

const permissionLabels: Record<(typeof API_KEY_SCOPES)[number], string> = {
  'database:read': 'Read databases', 'database:write': 'Write to databases',
  'cache:read': 'Read cache', 'cache:write': 'Write to cache',
  'storage:read': 'Read objects', 'storage:write': 'Write objects',
  'auth:admin': 'Administer authentication', 'auth:users': 'Access project authentication',
  'realtime:publish': 'Publish realtime messages', 'realtime:subscribe': 'Subscribe to realtime messages',
  'notifications:send': 'Send notifications', 'workflows:trigger': 'Trigger workflows',
  'ai:invoke': 'Invoke AI services', 'errors:write': 'Report errors',
  'secrets:read': 'Read secrets', 'events:publish': 'Publish events',
};

const permissionGroups = [
  { label: 'Data and storage', scopes: API_KEY_SCOPES.filter((scope) => /^(database|cache|storage):/.test(scope)) },
  { label: 'Messaging and automation', scopes: API_KEY_SCOPES.filter((scope) => /^(realtime|notifications|workflows|events):/.test(scope)) },
  { label: 'Identity and secrets', scopes: API_KEY_SCOPES.filter((scope) => /^(auth|secrets):/.test(scope)) },
  { label: 'AI and observability', scopes: API_KEY_SCOPES.filter((scope) => /^(ai|errors):/.test(scope)) },
];

const environmentIcons: Record<string, typeof Layers> = {
  DEVELOPMENT: Code2,
  STAGING: Layers,
  PRODUCTION: Rocket,
};

function EnvironmentsCard({ project }: { project: Project }) {
  const [copyStatus, setCopyStatus] = useState<'copied' | 'failed' | null>(null);

  const copyId = async () => {
    try {
      await navigator.clipboard.writeText(project.id);
      setCopyStatus('copied');
    } catch {
      setCopyStatus('failed');
    }
  };

  return (
    <Card title="Environments">
      {project.environments.length ? (
        <ul className="divide-y divide-ink-700">
          {project.environments.map((environment) => {
            const Icon = environmentIcons[environment.kind] ?? Layers;
            const kind = environment.kind.toLowerCase().replaceAll('_', ' ');
            const production = environment.kind === 'PRODUCTION';
            return (
              <li key={environment.id} className="flex items-center gap-3 py-2.5 first:pt-0 last:pb-0">
                <IconTile className={production ? 'size-8 border-warn/25 bg-warn/10 text-warn' : 'size-8 border-transparent bg-brand-100 text-brand-500'}>
                  <Icon size={16} strokeWidth={1.8} aria-hidden="true" />
                </IconTile>
                <span className="min-w-0 flex-1 break-words text-sm font-medium text-slate-100">{environment.name}</span>
                {environment.name.toLowerCase() !== kind && <span className="shrink-0"><Badge tone={production ? 'warn' : 'neutral'}>{kind}</Badge></span>}
              </li>
            );
          })}
        </ul>
      ) : <p className="text-sm text-slate-200">No environments yet.</p>}
      <div className="mt-4 border-t border-ink-700 pt-3">
        <div className="flex items-center justify-between gap-2">
          <p className="text-sm font-medium text-slate-100">Project ID</p>
          <Button type="button" variant="ghost" aria-label="Copy project ID" className="px-2 py-1.5" onClick={() => void copyId()}>
            {copyStatus === 'copied' ? <><Check size={14} aria-hidden="true" />Copied</> : <><Copy size={14} aria-hidden="true" />Copy</>}
          </Button>
        </div>
        <code className="mt-1.5 block select-all break-all rounded-lg border border-ink-700 bg-ink-950/40 px-2.5 py-2 font-mono text-xs text-slate-200">{project.id}</code>
        <p role="status" className={copyStatus === 'failed' ? 'mt-2 text-xs text-bad' : 'sr-only'}>
          {copyStatus === 'copied' ? 'Project ID copied.' : copyStatus === 'failed' ? 'Clipboard unavailable. Select and copy the ID above.' : ''}
        </p>
      </div>
    </Card>
  );
}

export function ProjectDetailPage() {
  const { projectId } = useParams();
  const { current } = useOrg();
  if (!current || !projectId) return <ErrorBanner message="Project not found" />;
  return <ProjectDetail key={`${current.id}/${projectId}`} orgId={current.id} projectId={projectId} role={current.role} />;
}

function ProjectDetail({ orgId, projectId, role }: { orgId: string; projectId: string; role: Role }) {
  const keyFormId = useId();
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
      {err && !showKey && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <div className="grid items-start gap-4 lg:grid-cols-3">
        <EnvironmentsCard key={p.id} project={p} />
        <Card title="API keys" className="lg:col-span-2" action={atLeast(role, 'ADMIN') ? <Button onClick={() => { setErr(null); setShowKey(true); }}>Create key</Button> : undefined}>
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

      {atLeast(role, 'ADMIN') && (
        <FirstApiRequest keysPath={`/orgs/${orgId}/projects/${p.id}/api-keys`} onKeyCreated={() => void keys.reload()} />
      )}

      {showKey && (
        <Modal title="Create API key" description="Name the key after the service that will use it and grant only the permissions it needs."
          className="max-w-3xl" onClose={() => { if (!busy) setShowKey(false); }}
          footer={(
            <div className="flex flex-wrap items-center justify-between gap-2.5">
              <p className="text-sm text-slate-200" role="status"><strong className="font-semibold text-slate-100">{scopes.length}</strong> of {API_KEY_SCOPES.length} permissions selected</p>
              <div className="ml-auto flex gap-2">
                <Button type="button" variant="secondary" disabled={busy} onClick={() => setShowKey(false)}>Cancel</Button>
                <Button type="submit" form={keyFormId} loading={busy} disabled={scopes.length === 0}>{!busy && <KeyRound size={16} aria-hidden="true" />}Create key</Button>
              </div>
            </div>
          )}>
          <form id={keyFormId} onSubmit={createKey} className="space-y-4">
            <Field label="Key name" placeholder="e.g. production backend" required value={keyName} onChange={(e) => setKeyName(e.target.value)} />
            <fieldset>
              <legend className="mb-2 text-sm font-semibold text-slate-100">Permissions</legend>
              <div className="grid items-start gap-3 sm:grid-cols-2">
                {permissionGroups.map((group) => (
                  <section key={group.label} className="min-w-0 rounded-xl border border-ink-700 bg-ink-950/40 p-2">
                    <h3 className="px-2 pb-2 text-xs font-semibold text-slate-200">{group.label}</h3>
                    <div className="grid gap-1.5">
                      {group.scopes.map((scope) => (
                        <label key={scope} className="flex cursor-pointer items-center gap-2.5 rounded-lg border border-transparent px-2 py-1 text-sm text-slate-100 hover:bg-ink-800 has-[:checked]:border-brand-500/30 has-[:checked]:bg-brand-100 has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-brand-500">
                          <span className="relative grid size-5 shrink-0 place-items-center">
                            <input type="checkbox" className="peer size-5 cursor-pointer appearance-none rounded-[5px] border border-slate-500 bg-ink-950 checked:border-btn-bg checked:bg-btn-bg focus-visible:ring-0 focus-visible:ring-offset-0 forced-colors:appearance-auto" checked={scopes.includes(scope)}
                              onChange={(e) => { const checked = e.target.checked; setScopes((cur) => checked ? [...cur, scope] : cur.filter((item) => item !== scope)); }} />
                            <Check size={14} strokeWidth={2.5} className="pointer-events-none absolute text-btn-text opacity-0 peer-checked:opacity-100 forced-colors:hidden" aria-hidden="true" />
                          </span>
                          <span className="min-w-0 flex-1 font-medium">{permissionLabels[scope]}<code className="block break-all text-xs font-normal text-slate-200">{scope}</code></span>
                        </label>
                      ))}
                    </div>
                  </section>
                ))}
              </div>
            </fieldset>
            {err && <ErrorBanner message={err} />}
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
