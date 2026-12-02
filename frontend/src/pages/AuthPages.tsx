import { useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { errMsg } from '../components/useAsync';
import { Button, ErrorBanner, Field, Spinner } from '../components/ui';

function Shell({ title, children, footer }: { title: string; children: ReactNode; footer: ReactNode }) {
  return (
    <div className="auth-backdrop grid min-h-screen place-items-center px-4">
      <div className="w-full max-w-sm">
        <div className="mb-6 flex items-center justify-center gap-2.5">
          <span className="grid h-7 w-7 place-items-center rounded-md bg-gradient-to-br from-signature-from to-signature-to text-sm font-semibold text-btn-text">N</span>
          <span className="text-base font-medium text-slate-50">NEXORA</span>
        </div>
        <div className="surface rounded-xl p-7">
          <h1 className="mb-4 text-base font-medium text-slate-50">{title}</h1>{children}
        </div>
        <p className="mt-4 text-center text-sm text-slate-400">{footer}</p>
      </div>
    </div>
  );
}

export function LoginPage() {
  const { login } = useAuth();
  const nav = useNavigate();
  const [email, setEmail] = useState(''); const [password, setPassword] = useState(''); const [code, setCode] = useState('');
  const [needCode, setNeedCode] = useState(false);
  const [error, setError] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  const [providers, setProviders] = useState<string[]>([]);
  useEffect(() => { api<string[]>('/auth/oauth/providers', { auth: false }).then((p) => setProviders(Array.isArray(p) ? p : [])).catch(() => setProviders([])); }, []);
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setError(null);
    try { await login(email, password, needCode ? code : undefined); nav('/'); }
    catch (err) {
      if (err instanceof Error && err.message === 'MFA_REQUIRED') { setNeedCode(true); setError(null); }
      else setError(errMsg(err));
    } finally { setBusy(false); }
  };
  const label = (p: string) => ({ github: 'GitHub', google: 'Google', keycloak: 'Single sign-on' }[p] ?? p);
  return (
    <Shell title="Sign in" footer={<><Link className="text-brand-400 hover:underline" to="/register">Create an account</Link> · <Link className="text-brand-400 hover:underline" to="/forgot-password">Forgot password?</Link></>}>
      <form onSubmit={submit} className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <Field label="Email" type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} readOnly={needCode} />
        <Field label="Password" type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} readOnly={needCode} />
        {needCode && <Field label="Authenticator or recovery code" autoComplete="one-time-code" required autoFocus value={code} onChange={(e) => setCode(e.target.value)} hint="Enter the 6-digit code from your authenticator app" />}
        <Button type="submit" loading={busy} className="w-full">{needCode ? 'Verify and sign in' : 'Sign in'}</Button>
      </form>
      {providers.length > 0 && !needCode && (
        <div className="mt-4 space-y-2 border-t border-ink-700 pt-4">
          {providers.map((p) => <a key={p} href={`/api/v1/auth/oauth/${p}/start`} className="block rounded-lg border border-ink-600 px-3.5 py-2 text-center text-sm text-slate-100 transition-colors hover:bg-ink-800">Continue with {label(p)}</a>)}
        </div>
      )}
    </Shell>
  );
}

export function OAuthCallbackPage() {
  const { completeOAuth } = useAuth();
  const nav = useNavigate();
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    const p = new URLSearchParams(window.location.search);
    const code = p.get('code');
    window.history.replaceState({}, '', window.location.pathname);   // keep the one-time code out of history
    if (!code) { setError('Sign-in was not completed. Please try again.'); return; }
    completeOAuth(code).then(() => nav('/', { replace: true })).catch((e) => setError(errMsg(e)));
  }, [completeOAuth, nav]);
  return (
    <Shell title="Signing you in" footer={<Link className="text-brand-400 hover:underline" to="/login">Back to sign in</Link>}>
      {error ? <ErrorBanner message={error} /> : <div className="grid place-items-center py-6"><Spinner /></div>}
    </Shell>
  );
}

export function RegisterPage() {
  const { register } = useAuth();
  const nav = useNavigate();
  const [name, setName] = useState(''); const [email, setEmail] = useState(''); const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null); const [fields, setFields] = useState<Record<string, string>>({}); const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setError(null); setFields({});
    if (password.length < 10) { setFields({ password: 'must be 10-128 characters' }); setBusy(false); return; }
    try { await register(email, password, name); nav('/'); } catch (err) {
      if (err instanceof ApiError && err.fieldErrors) setFields(err.fieldErrors); else setError(errMsg(err));
    } finally { setBusy(false); }
  };
  return (
    <Shell title="Create your account" footer={<>Already registered? <Link className="text-brand-400 hover:underline" to="/login">Sign in</Link></>}>
      <form onSubmit={submit} className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <Field label="Name" required value={name} error={fields.displayName} onChange={(e) => setName(e.target.value)} />
        <Field label="Email" type="email" autoComplete="email" required value={email} error={fields.email} onChange={(e) => setEmail(e.target.value)} />
        <Field label="Password" type="password" autoComplete="new-password" required value={password} error={fields.password} hint="At least 10 characters" onChange={(e) => setPassword(e.target.value)} />
        <Button type="submit" loading={busy} className="w-full">Create account</Button>
      </form>
    </Shell>
  );
}

export function ForgotPasswordPage() {
  const [step, setStep] = useState<'request' | 'confirm' | 'done'>('request');
  const [email, setEmail] = useState(''); const [token, setToken] = useState(''); const [pw, setPw] = useState('');
  const [error, setError] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  const run = async (fn: () => Promise<void>) => { setBusy(true); setError(null); try { await fn(); } catch (e) { setError(errMsg(e)); } finally { setBusy(false); } };
  return (
    <Shell title="Reset password" footer={<Link className="text-brand-400 hover:underline" to="/login">Back to sign in</Link>}>
      {error && <div className="mb-4"><ErrorBanner message={error} /></div>}
      {step === 'request' && (
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); void run(async () => { await api('/auth/password-reset/request', { method: 'POST', body: { email }, auth: false }); setStep('confirm'); }); }}>
          <Field label="Email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
          <Button type="submit" loading={busy} className="w-full">Send reset token</Button>
        </form>
      )}
      {step === 'confirm' && (
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); void run(async () => { await api('/auth/password-reset/confirm', { method: 'POST', body: { token, newPassword: pw }, auth: false }); setStep('done'); }); }}>
          <p className="text-sm text-slate-400">If an account exists for that email, a one-time token has been sent. Paste it below.</p>
          <Field label="Reset token" required value={token} onChange={(e) => setToken(e.target.value)} />
          <Field label="New password" type="password" autoComplete="new-password" required minLength={10} value={pw} onChange={(e) => setPw(e.target.value)} />
          <Button type="submit" loading={busy} className="w-full">Set new password</Button>
        </form>
      )}
      {step === 'done' && <p className="text-sm text-good">Password updated. All sessions were signed out — you can sign in now.</p>}
    </Shell>
  );
}
