import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field } from '../components/ui';
import { ProjectScope, SecretModal, Section, Table, Tabs, fmtDate, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface AuthUser { id: string; email: string; displayName: string | null; lockedUntil: string | null; createdAt: string }
interface Secret { name: string; createdAt: string; updatedAt: string }
interface Security { mfaEnabled: boolean; hasPassword: boolean; oauthProviders: string[] }
interface Session { id: string; userAgent: string | null; createdAt: string; lastUsedAt: string }

export function AuthenticationPage() {
  const [tab, setTab] = useState('users');
  return (
    <ProjectScope title="Authentication" subtitle="End-user authentication for your apps, project secrets, and your own account security.">
      {(s) => (
        <>
          <Tabs tabs={[{ id: 'users', label: 'App users' }, { id: 'secrets', label: 'Secrets' }, { id: 'account', label: 'My security' }]} value={tab} onChange={setTab} />
          {tab === 'users' && <Users s={s} />}
          {tab === 'secrets' && <Secrets s={s} />}
          {tab === 'account' && <Account />}
        </>
      )}
    </ProjectScope>
  );
}

function Users({ s }: { s: Scope }) {
  const q = useAsync(() => (atLeast(s.role, 'DEVELOPER') ? api<AuthUser[]>(`${s.base}/auth-users`) : Promise.resolve([])), [s.base]);
  const [del, setDel] = useState<AuthUser | null>(null); const [err, setErr] = useState<string | null>(null);
  const remove = async () => { if (!del) return; try { await api(`${s.base}/auth-users/${del.id}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      <Card className="mb-5"><p className="text-sm text-slate-300">Your app signs users up and in with an API key that has the <code className="rounded bg-ink-900 px-1">auth:users</code> scope:</p>
        <pre className="mt-2 overflow-x-auto rounded-xl border border-ink-700 bg-ink-900 p-3 text-xs text-slate-300">{`POST /data/v1/auth/signup   {"email","password"}  →  accessToken (1 h, scoped to this project)
POST /data/v1/auth/signin   {"email","password"}
POST /data/v1/auth/verify   {"token"}             →  {valid, userId, email}`}</pre></Card>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="App users" state={q}>
        <Table rows={q.data ?? []} rowKey={(u) => u.id} empty={<EmptyState title="No users yet" body="Users appear here after they sign up through your app." />}
          columns={[{ header: 'Email', render: (u) => u.email }, { header: 'Name', render: (u) => u.displayName ?? '—' }, { header: 'Status', render: (u) => u.lockedUntil && new Date(u.lockedUntil) > new Date() ? <Badge tone="warn">locked</Badge> : <Badge tone="good">active</Badge> },
            { header: 'Joined', render: (u) => fmtDate(u.createdAt) }, { header: '', className: 'text-right', render: (u) => atLeast(s.role, 'ADMIN') && <Button variant="ghost" onClick={() => setDel(u)}>Delete</Button> }]} />
      </Section>
      {del && <ConfirmDialog title="Delete user" message={`Permanently delete ${del.email}? They will no longer be able to sign in.`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Secrets({ s }: { s: Scope }) {
  const canRead = atLeast(s.role, 'DEVELOPER'); const canWrite = atLeast(s.role, 'ADMIN');
  const q = useAsync(() => (canRead ? api<Secret[]>(`${s.base}/secrets`) : Promise.resolve([])), [s.base]);
  const [name, setName] = useState(''); const [value, setValue] = useState(''); const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const [del, setDel] = useState<Secret | null>(null);
  const save = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`${s.base}/secrets`, { method: 'PUT', body: { name, value } }); setName(''); setValue(''); await q.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/secrets/${del.name}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      <Section title="Secrets" state={q}>
        <p className="mb-3 text-xs text-slate-500">Encrypted at rest. Values are write-only here; your runtime reads them with an API key scoped <code>secrets:read</code> via <code>GET /data/v1/secrets/NAME</code>.</p>
        {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
        <Table rows={q.data ?? []} rowKey={(x) => x.name} empty={<p className="text-sm text-slate-500">No secrets.</p>}
          columns={[{ header: 'Name', render: (x) => <code>{x.name}</code> }, { header: 'Updated', render: (x) => fmtDate(x.updatedAt) }, { header: '', className: 'text-right', render: (x) => canWrite && <Button variant="ghost" onClick={() => setDel(x)}>Delete</Button> }]} />
      </Section>
      {canWrite && (
        <Card title="Add or replace a secret">
          <form onSubmit={save} className="grid gap-3 md:grid-cols-3 md:items-end">
            <Field label="Name" value={name} onChange={(e) => setName(e.target.value.toUpperCase())} placeholder="STRIPE_API_KEY" required pattern="[A-Z][A-Z0-9_]{0,99}" />
            <Field label="Value" type="password" value={value} onChange={(e) => setValue(e.target.value)} autoComplete="off" required />
            <Button type="submit" loading={busy}>Save secret</Button>
          </form>
        </Card>
      )}
      {del && <ConfirmDialog title="Delete secret" message={`Delete ${del.name}? Apps reading it will start receiving 404.`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Account() {
  const sec = useAsync(() => api<Security>('/account/security'), []);
  const sessions = useAsync(() => api<Session[]>('/account/sessions'), []);
  const [setup, setSetup] = useState<{ secret: string; otpauthUri: string } | null>(null);
  const [code, setCode] = useState(''); const [codes, setCodes] = useState<string[] | null>(null);
  const [pw, setPw] = useState(''); const [disableCode, setDisableCode] = useState(''); const [disabling, setDisabling] = useState(false);
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);

  const begin = async () => { setErr(null); try { setSetup(await api('/account/mfa/setup', { method: 'POST' })); } catch (e) { setErr(errMsg(e)); } };
  const enable = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { const r = await api<{ recoveryCodes: string[] }>('/account/mfa/enable', { method: 'POST', body: { code } }); setCodes(r.recoveryCodes); setSetup(null); setCode(''); await sec.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const disable = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api('/account/mfa/disable', { method: 'POST', body: { password: pw, code: disableCode } }); setDisabling(false); setPw(''); setDisableCode(''); await sec.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const revoke = async (id: string) => { try { await api(`/account/sessions/${id}`, { method: 'DELETE' }); await sessions.reload(); } catch (e) { setErr(errMsg(e)); } };

  return (
    <>
      {err && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <Section title="Two-factor authentication" state={sec}>
        {sec.data?.mfaEnabled ? (
          <div className="space-y-3">
            <p className="text-sm text-slate-300"><Badge tone="good">enabled</Badge> Sign-in requires a code from your authenticator app (or a recovery code).</p>
            {!disabling ? <Button variant="secondary" onClick={() => setDisabling(true)}>Disable…</Button> : (
              <form onSubmit={disable} className="grid max-w-md gap-3">
                {sec.data.hasPassword && <Field label="Password" type="password" value={pw} onChange={(e) => setPw(e.target.value)} required />}
                <Field label="Authenticator or recovery code" value={disableCode} onChange={(e) => setDisableCode(e.target.value)} required />
                <div className="flex gap-2"><Button type="submit" variant="danger" loading={busy}>Disable 2FA</Button><Button type="button" variant="secondary" onClick={() => setDisabling(false)}>Cancel</Button></div>
              </form>
            )}
          </div>
        ) : setup ? (
          <form onSubmit={enable} className="max-w-md space-y-3">
            <p className="text-sm text-slate-300">Add this account to an authenticator app (enter the key manually, or open the link on your phone), then confirm with a code.</p>
            <pre className="whitespace-pre-wrap break-all rounded-xl border border-ink-600 bg-ink-900 p-3 text-xs text-brand-600">{setup.secret}</pre>
            <a className="text-xs text-brand-600 underline" href={setup.otpauthUri}>Open in authenticator app</a>
            <Field label="6-digit code" inputMode="numeric" pattern="\d{6}" value={code} onChange={(e) => setCode(e.target.value)} required />
            <div className="flex gap-2"><Button type="submit" loading={busy}>Enable</Button><Button type="button" variant="secondary" onClick={() => setSetup(null)}>Cancel</Button></div>
          </form>
        ) : (
          <div className="space-y-3"><p className="text-sm text-slate-400">Protect your account with a time-based one-time code.</p><Button onClick={() => void begin()}>Set up 2FA</Button></div>
        )}
        {(sec.data?.oauthProviders ?? []).length > 0 && <p className="mt-4 text-xs text-slate-500">Linked sign-in providers: {sec.data!.oauthProviders.join(', ')}. Provider sign-in does not use Infralio 2FA.</p>}
      </Section>
      <Section title="Active sessions" state={sessions}>
        <Table rows={sessions.data ?? []} rowKey={(x) => x.id} empty={<p className="text-sm text-slate-500">No active sessions.</p>}
          columns={[{ header: 'Device', render: (x) => <span className="text-xs">{x.userAgent ?? 'Unknown'}</span> }, { header: 'Signed in', render: (x) => fmtDate(x.createdAt) }, { header: 'Last active', render: (x) => fmtDate(x.lastUsedAt) }, { header: '', className: 'text-right', render: (x) => <Button variant="ghost" onClick={() => void revoke(x.id)}>Revoke</Button> }]} />
      </Section>
      {codes && <SecretModal title="Recovery codes" secret={codes.join('\n')} note="Store these somewhere safe. Each works once if you lose your authenticator. They will not be shown again." onClose={() => setCodes(null)} />}
    </>
  );
}
