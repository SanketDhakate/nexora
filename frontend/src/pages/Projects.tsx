import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { motion } from 'framer-motion';
import { FolderClosed } from 'lucide-react';
import { api, ApiError } from '../api/client';
import { atLeast, type Project } from '../api/types';
import { useOrg } from '../auth/OrgContext';
import { Button, Card, EmptyState, ErrorBanner, Field, Modal, PageHeader, Spinner, Textarea } from '../components/ui';
import { errMsg, useAsync } from '../components/useAsync';

const EASE = [0.22, 1, 0.36, 1] as const;

export function ProjectsPage() {
  const { current } = useOrg();
  const orgId = current!.id;
  const canCreate = atLeast(current!.role, 'DEVELOPER');
  const { data, error, loading, reload } = useAsync(() => api<Project[]>(`/orgs/${orgId}/projects`), [orgId]);
  const [creating, setCreating] = useState(false);
  const [name, setName] = useState(''); const [description, setDescription] = useState('');
  const [formError, setFormError] = useState<string | null>(null); const [busy, setBusy] = useState(false);

  const close = () => { setCreating(false); setName(''); setDescription(''); setFormError(null); };
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setFormError(null);
    try { await api(`/orgs/${orgId}/projects`, { method: 'POST', body: { name, description: description || null } }); close(); await reload(); }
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
                <Link to={`/projects/${p.id}`} className="block">
                  <Card className="surface-hover h-full hover:border-brand-500/40">
                    <h3 className="font-medium text-slate-50">{p.name}</h3>
                    <p className="mt-0.5 font-mono text-xs text-slate-500">{p.slug}</p>
                    <p className="mt-3 line-clamp-2 text-sm text-slate-400">{p.description || 'No description'}</p>
                    <p className="mt-3 text-xs text-slate-500">{p.environments.length} environments · {p.region}</p>
                  </Card>
                </Link>
              </motion.div>))}
          </div>}
      {creating && (
        <Modal title="New project" onClose={close}>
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
