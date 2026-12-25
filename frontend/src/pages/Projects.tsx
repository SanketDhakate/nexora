import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { motion } from 'framer-motion';
import { ChevronRight, FolderClosed, Globe } from 'lucide-react';
import { api, ApiError } from '../api/client';
import { atLeast, type Project } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, Card, EmptyState, ErrorBanner, Field, IconTile, Modal, PageHeader, Spinner, Textarea } from '../components/ui';
import { errMsg, useAsync } from '../components/useAsync';

const EASE = [0.22, 1, 0.36, 1] as const;

export function ProjectsPage() {
  const { current } = useOrg();
  const navigate = useNavigate();
  const orgId = current!.id;
  const canCreate = atLeast(current!.role, 'DEVELOPER');
  const { data, error, loading, reload } = useAsync(() => api<Project[]>(`/orgs/${orgId}/projects`), [orgId]);
  const [searchParams, setSearchParams] = useSearchParams();
  const creating = canCreate && searchParams.get('create') === '1';
  const [name, setName] = useState(''); const [description, setDescription] = useState('');
  const [formError, setFormError] = useState<string | null>(null); const [busy, setBusy] = useState(false);

  const setCreating = (open: boolean) => {
    const params = new URLSearchParams(searchParams);
    if (open) params.set('create', '1');
    else params.delete('create');
    setSearchParams(params, { replace: true });
  };
  const close = () => { setCreating(false); setName(''); setDescription(''); setFormError(null); };
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setFormError(null);
    try {
      const project = await api<Project>(`/orgs/${orgId}/projects`, { method: 'POST', body: { name, description: description || null } });
      navigate(`/projects/${project.id}`, { replace: true });
    }
    catch (err) { setFormError(err instanceof ApiError && err.code === 'QUOTA_EXCEEDED' ? `${err.message}. Upgrade your plan to add more.` : errMsg(err)); }
    finally { setBusy(false); }
  };

  return (
    <>
      <PageHeader title="Projects" subtitle="Each project has development, staging and production environments."
        action={canCreate ? <Button onClick={() => setCreating(true)}>New project</Button> : undefined} />
      {loading && !data ? <div className="grid place-items-center py-16"><Spinner /></div>
        : error ? <ErrorBanner message={error} onRetry={reload} />
        : data && data.length === 0 ? <EmptyState icon={<FolderClosed size={20} strokeWidth={1.5} />} title="No projects yet" body={canCreate ? 'Create a project to get API keys and environments.' : 'Ask an admin or developer to create a project.'}
            action={canCreate ? <Button onClick={() => setCreating(true)}>New project</Button> : undefined} />
        : <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {data?.map((p, i) => (
              <motion.div key={p.id} initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.22, delay: Math.min(i * 0.04, 0.3), ease: EASE }}>
                <Link to={`/projects/${p.id}`} className="project-card-link block h-full rounded-xl">
                  <Card className="surface-hover h-full hover:border-brand-500/40">
                    <div className="mb-5 flex items-start justify-between gap-3">
                      <IconTile className="border-transparent bg-brand-100 text-brand-500"><FolderClosed size={18} aria-hidden="true" /></IconTile>
                      <Badge><span className="inline-flex items-center gap-1.5"><Globe size={12} aria-hidden="true" />{p.region}</span></Badge>
                    </div>
                    <div className="flex items-start justify-between gap-2">
                      <h2 className="min-w-0 break-words text-lg font-semibold tracking-tight text-slate-50">{p.name}</h2>
                      <ChevronRight className="project-card-chevron mt-1 shrink-0 text-brand-500" size={17} aria-hidden="true" />
                    </div>
                    <p className="mt-0.5 break-all font-mono text-xs text-slate-200">{p.slug}</p>
                    {p.description && <p className="mt-3 line-clamp-2 text-sm text-slate-200">{p.description}</p>}
                    <div className="mt-4 border-t border-ink-700 pt-3">
                      <p className="mb-1.5 text-xs font-semibold text-slate-200">{p.environments.length} {p.environments.length === 1 ? 'environment' : 'environments'}</p>
                      {p.environments.length > 0 && <ul aria-label="Environments" className="flex flex-wrap gap-1.5">
                        {p.environments.map((environment) => (
                          <li key={environment.id} data-kind={environment.kind} className="project-environment max-w-full break-words rounded-md border border-ink-700 bg-ink-950/50 px-2 py-0.5 text-xs text-slate-200">{environment.name}</li>
                        ))}
                      </ul>}
                    </div>
                  </Card>
                </Link>
              </motion.div>))}
          </div>}
      {creating && (
        <Modal title="New project" className="console-dialog-indigo-edge" onClose={close}>
          <form onSubmit={submit} className="space-y-4">
            {formError && <ErrorBanner message={formError} />}
            <Field label="Name" required maxLength={120} value={name} onChange={(e) => setName(e.target.value)} />
            <Textarea label="Description" maxLength={500} value={description} onChange={(e) => setDescription(e.target.value)} />
            <div className="flex justify-end gap-2"><Button type="button" variant="secondary" onClick={close}>Cancel</Button><Button type="submit" loading={busy}>Create project</Button></div>
          </form>
        </Modal>)}
    </>
  );
}
