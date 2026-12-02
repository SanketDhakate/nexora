import { useState, type FormEvent } from 'react';
import { toast } from 'sonner';
import { api } from '../api/client';
import { atLeast, type Member, type Role } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, Card, ConfirmDialog, ErrorBanner, Field, Modal, PageHeader, Spinner } from '../components/ui';
import { errMsg, useAsync } from '../components/useAsync';

const ROLES: Role[] = ['VIEWER', 'DEVELOPER', 'ADMIN', 'OWNER'];

export function TeamPage() {
  const { current, reload: reloadOrgs } = useOrg();
  const { user } = useAuth();
  const orgId = current!.id; const myRole = current!.role;
  const { data, error, loading, reload } = useAsync(() => api<Member[]>(`/orgs/${orgId}/members`), [orgId]);
  const [adding, setAdding] = useState(false); const [email, setEmail] = useState(''); const [role, setRole] = useState<Role>('DEVELOPER');
  const [toRemove, setToRemove] = useState<Member | null>(null); const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  // Owners can grant any role; admins only DEVELOPER/VIEWER (server enforces the same rule).
  const grantable = ROLES.filter((r) => myRole === 'OWNER' || !atLeast(r, 'ADMIN'));
  const canManage = (m: Member) => atLeast(myRole, 'ADMIN') && (myRole === 'OWNER' || !atLeast(m.role, 'ADMIN'));

  const act = async (fn: () => Promise<unknown>, after?: () => void) => {
    setBusy(true); setErr(null);
    try { await fn(); after?.(); await reload(); } catch (e) { const m = errMsg(e); setErr(m); toast.error(m); } finally { setBusy(false); }
  };
  const add = (e: FormEvent) => { e.preventDefault(); void act(() => api(`/orgs/${orgId}/members`, { method: 'POST', body: { email, role } }), () => { setAdding(false); setEmail(''); toast.success(`Added ${email} to the team`); }); };

  return (
    <>
      <PageHeader title="Team" subtitle="Members must already have a NEXORA account (email invitations arrive with Notifications in Phase 6)."
        action={atLeast(myRole, 'ADMIN') ? <Button onClick={() => { setErr(null); setAdding(true); }}>Add member</Button> : undefined} />
      {err && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <Card>
        {loading && !data ? <Spinner /> : error ? <ErrorBanner message={error} onRetry={reload} /> : (
          <table className="w-full text-sm">
            <thead><tr className="text-left text-xs text-slate-500"><th className="pb-2">Member</th><th className="pb-2">Role</th><th className="pb-2 text-right">Actions</th></tr></thead>
            <tbody className="divide-y divide-ink-700">
              {data?.map((m) => (
                <tr key={m.userId}>
                  <td className="py-3"><p className="text-slate-100">{m.displayName} {m.userId === user?.id && <Badge>you</Badge>}</p><p className="text-xs text-slate-500">{m.email}</p></td>
                  <td className="py-3">{canManage(m) ? (
                    <select aria-label={`Role for ${m.email}`} value={m.role} disabled={busy} className="rounded-lg border border-ink-600 bg-ink-900 px-2 py-1 text-sm"
                      onChange={(e) => void act(() => api(`/orgs/${orgId}/members/${m.userId}`, { method: 'PATCH', body: { role: e.target.value } }), () => { if (m.userId === user?.id) void reloadOrgs(); })}>
                      {grantable.concat(grantable.includes(m.role) ? [] : [m.role]).map((r) => <option key={r} value={r}>{r}</option>)}
                    </select>) : <Badge>{m.role}</Badge>}</td>
                  <td className="py-3 text-right">
                    {(canManage(m) || m.userId === user?.id) && <Button variant="ghost" onClick={() => setToRemove(m)}>{m.userId === user?.id ? 'Leave' : 'Remove'}</Button>}
                  </td>
                </tr>))}
            </tbody>
          </table>)}
      </Card>
      {adding && (
        <Modal title="Add member" onClose={() => setAdding(false)}>
          <form onSubmit={add} className="space-y-4">
            {err && <ErrorBanner message={err} />}
            <Field label="Email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
            <div><label htmlFor="new-role" className="mb-1 block text-xs font-medium text-slate-400">Role</label>
              <select id="new-role" value={role} onChange={(e) => setRole(e.target.value as Role)} className="w-full rounded-lg border border-ink-600 bg-ink-900 px-3 py-2 text-sm">
                {grantable.map((r) => <option key={r} value={r}>{r}</option>)}</select></div>
            <div className="flex justify-end gap-2"><Button type="button" variant="secondary" onClick={() => setAdding(false)}>Cancel</Button><Button type="submit" loading={busy}>Add member</Button></div>
          </form>
        </Modal>)}
      {toRemove && <ConfirmDialog title={toRemove.userId === user?.id ? 'Leave organization' : 'Remove member'} busy={busy}
        message={toRemove.userId === user?.id ? 'You will lose access to this organization.' : `Remove ${toRemove.email} from this organization?`}
        confirmLabel={toRemove.userId === user?.id ? 'Leave' : 'Remove'} onCancel={() => setToRemove(null)}
        onConfirm={() => { const m = toRemove; void act(() => api(`/orgs/${orgId}/members/${m.userId}`, { method: 'DELETE' }), () => { setToRemove(null); toast.success(m.userId === user?.id ? 'You left the organization' : `Removed ${m.email}`); if (m.userId === user?.id) void reloadOrgs(); }); }} />}
    </>
  );
}
