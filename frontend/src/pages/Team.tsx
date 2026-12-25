import { useState, type FormEvent } from 'react';
import { Code2, Eye, Info, LogOut, Shield, ShieldCheck, UserMinus, UserPlus } from 'lucide-react';
import { toast } from 'sonner';
import { api, ApiError } from '../api/client';
import { atLeast, type Member, type Role } from '../api/types';
import { useAuth } from '../auth/AuthContext';
import { useOrg } from '../auth/OrgContext';
import { Badge, Button, Card, ConfirmDialog, ErrorBanner, Field, Modal, PageHeader, Spinner } from '../components/ui';
import { errMsg, useAsync } from '../components/useAsync';
import { ChoiceField, ChoiceMenu, type Choice } from '../components/ChoiceMenu';

const ROLES: Role[] = ['VIEWER', 'DEVELOPER', 'ADMIN', 'OWNER'];
const roleDetails: Record<Role, Omit<Choice, 'value'>> = {
  VIEWER: { label: 'Viewer', description: 'Read workspace and project information', icon: <Eye size={16} /> },
  DEVELOPER: { label: 'Developer', description: 'Create projects and configure services', icon: <Code2 size={16} /> },
  ADMIN: { label: 'Admin', description: 'Manage access, API keys, and production deployments', icon: <Shield size={16} /> },
  OWNER: { label: 'Owner', description: 'Manage organization ownership and all roles', icon: <ShieldCheck size={16} /> },
};
const roleChoice = (role: Role) => ({ value: role, ...roleDetails[role] });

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
  const owners = data?.filter((member) => member.role === 'OWNER') ?? [];
  const soleOwnerId = owners.length === 1 ? owners[0].userId : null;
  const ownerNotice = 'Assign the Owner role to another member before you change your role or leave.';

  const act = async (fn: () => Promise<unknown>, after?: () => void) => {
    setBusy(true); setErr(null);
    try {
      await fn(); after?.(); await reload();
    } catch (error) {
      if (error instanceof ApiError && error.code === 'LAST_OWNER') {
        setToRemove(null);
        setErr('This organization must keep at least one owner. Assign the Owner role to another member first.');
        await reload();
      } else {
        setErr(errMsg(error));
      }
    } finally {
      setBusy(false);
    }
  };
  const add = (e: FormEvent) => { e.preventDefault(); void act(() => api(`/orgs/${orgId}/members`, { method: 'POST', body: { email, role } }), () => { setAdding(false); setEmail(''); toast.success(`Added ${email} to the team`); }); };

  return (
    <>
      <PageHeader title="Team" subtitle="Manage organization access for people who already have an Infralio account."
        action={atLeast(myRole, 'ADMIN') ? <Button disabled={busy} onClick={() => { setErr(null); setRole('DEVELOPER'); setAdding(true); }}><UserPlus size={16} aria-hidden="true" />Add member</Button> : undefined} />
      {err && !adding && !toRemove && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <Card title="Members">
        {loading && !data ? <Spinner /> : error ? <ErrorBanner message={error} onRetry={reload} /> : (
          <table className="w-full table-fixed text-sm sm:table-auto">
            <thead><tr className="border-b border-ink-700 text-left text-xs text-slate-500"><th scope="col" className="pb-2.5">Member</th><th scope="col" className="pb-2.5">Role</th><th scope="col" className="pb-2.5 text-right">Actions</th></tr></thead>
            <tbody className="divide-y divide-ink-700">
              {data?.map((m) => (
                <tr key={m.userId}>
                  <td className="py-3 pr-2"><p className="break-words font-medium text-slate-100">{m.displayName} {m.userId === user?.id && <Badge>you</Badge>}</p><p className="break-words text-xs text-slate-500">{m.email}</p></td>
                  <td className="py-3">{canManage(m) && m.userId !== soleOwnerId ? (
                    <ChoiceMenu label={`Role for ${m.email}`} value={m.role} disabled={busy} className="max-w-36 px-2 sm:px-3"
                      choices={grantable.concat(grantable.includes(m.role) ? [] : [m.role]).map(roleChoice)}
                      onChange={(nextRole) => {
                        if (nextRole !== m.role) void act(() => api(`/orgs/${orgId}/members/${m.userId}`, { method: 'PATCH', body: { role: nextRole } }), () => { if (m.userId === user?.id) void reloadOrgs(); });
                      }} />) : <Badge>{roleDetails[m.role].label}</Badge>}</td>
                  <td className="py-3 text-right align-middle">
                    {m.userId === soleOwnerId ? (
                      <span className="text-xs font-medium text-slate-200">Only owner</span>
                    ) : m.userId === user?.id ? (
                      <Button variant="ghost" aria-label="Leave organization" disabled={busy} className="border border-bad/25 bg-bad/5 px-2.5 text-bad hover:bg-bad/10 hover:text-bad" onClick={() => { setErr(null); setToRemove(m); }}>
                        <LogOut size={15} className="hidden sm:block" aria-hidden="true" />Leave
                      </Button>
                    ) : canManage(m) && (
                      <Button variant="ghost" aria-label={`Remove ${m.displayName || m.email}`} disabled={busy} className="px-2.5 hover:text-bad" onClick={() => { setErr(null); setToRemove(m); }}>
                        <UserMinus size={15} className="hidden sm:block" aria-hidden="true" />Remove
                      </Button>
                    )}
                  </td>
                </tr>))}
            </tbody>
          </table>)}
        {!error && soleOwnerId && soleOwnerId === user?.id && (
          <p className="mt-3 flex items-start gap-2.5 rounded-lg border border-ink-700 bg-ink-950/40 px-3 py-2.5 text-sm text-slate-200">
            <Info size={16} className="mt-0.5 shrink-0 text-brand-500" aria-hidden="true" />{ownerNotice}
          </p>
        )}
      </Card>
      {adding && (
        <Modal title="Add member" className="console-dialog-indigo-edge" onClose={() => setAdding(false)}>
          <form onSubmit={add} className="space-y-4">
            {err && <ErrorBanner message={err} />}
            <Field label="Email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
            <ChoiceField label="Role" value={role} onChange={(value) => setRole(value as Role)} choices={grantable.map(roleChoice)} disabled={busy} />
            <div className="flex justify-end gap-2"><Button type="button" variant="secondary" onClick={() => setAdding(false)}>Cancel</Button><Button type="submit" loading={busy}>Add member</Button></div>
          </form>
        </Modal>)}
      {toRemove && <ConfirmDialog title={toRemove.userId === user?.id ? 'Leave organization' : 'Remove member'} busy={busy} error={err ?? undefined}
        message={toRemove.userId === user?.id ? 'You will lose access to this organization.' : `Remove ${toRemove.email} from this organization?`}
        confirmLabel={toRemove.userId === user?.id ? 'Leave' : 'Remove'} onCancel={() => setToRemove(null)}
        onConfirm={() => { const m = toRemove; void act(() => api(`/orgs/${orgId}/members/${m.userId}`, { method: 'DELETE' }), () => { setToRemove(null); toast.success(m.userId === user?.id ? 'You left the organization' : `Removed ${m.email}`); if (m.userId === user?.id) void reloadOrgs(); }); }} />}
    </>
  );
}
