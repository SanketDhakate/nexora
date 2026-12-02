import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import type { Org } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { useOrg } from '../auth/OrgContext';
import { Button, ErrorBanner, Field } from '../components/ui';
import { errMsg } from '../components/useAsync';

export function CreateOrgPage() {
  const { reload } = useOrg(); const { logout } = useAuth();
  const [name, setName] = useState(''); const [error, setError] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setError(null);
    try { const o = await api<Org>('/orgs', { method: 'POST', body: { name } }); await reload(o.id); } catch (x) { setError(errMsg(x)); } finally { setBusy(false); }
  };
  return (
    <div className="grid min-h-screen place-items-center px-4">
      <form onSubmit={submit} className="w-full max-w-sm space-y-4 rounded-xl border border-ink-700 bg-ink-850 p-6">
        <h1 className="text-base font-medium text-slate-50">Create your organization</h1>
        <p className="text-sm text-slate-400">Organizations own projects, members and billing.</p>
        {error && <ErrorBanner message={error} />}
        <Field label="Organization name" required maxLength={120} value={name} onChange={(e) => setName(e.target.value)} />
        <Button type="submit" loading={busy} className="w-full">Create organization</Button>
        <Button type="button" variant="ghost" className="w-full" onClick={() => void logout()}>Sign out</Button>
      </form>
    </div>
  );
}
