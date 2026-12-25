import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import type { Org } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { useOrg } from '../auth/OrgContext';
import { Button, ErrorBanner, Field } from '../components/ui';
import { errMsg } from '../components/useAsync';
import { AccessLayout } from '../components/AccessLayout';

export function CreateOrgPage() {
  const { reload } = useOrg(); const { logout } = useAuth();
  const [name, setName] = useState(''); const [error, setError] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setError(null);
    try { const o = await api<Org>('/orgs', { method: 'POST', body: { name } }); await reload(o.id); } catch (x) { setError(errMsg(x)); } finally { setBusy(false); }
  };
  return (
    <AccessLayout title="Create your organization" description="Give your team a shared workspace for projects, access, and billing."
      footer={<button type="button" className="font-medium text-brand-500 hover:underline" onClick={() => void logout()}>Sign out</button>}>
      <form onSubmit={submit} className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <Field label="Organization name" required maxLength={120} value={name} onChange={(e) => setName(e.target.value)} />
        <Button type="submit" loading={busy} className="w-full">Create organization</Button>
      </form>
    </AccessLayout>
  );
}
