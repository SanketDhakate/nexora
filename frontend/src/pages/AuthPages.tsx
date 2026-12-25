import { useEffect, useLayoutEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, ApiError } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { errMsg } from '../components/useAsync';
import { Button, ErrorBanner, Field, Spinner } from '../components/ui';
import { AccessLayout } from '../components/AccessLayout';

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
    <AccessLayout title="Sign in" description="Manage your projects and infrastructure." footer={<>New to Infralio? <Link to="/register">Create an account</Link></>}>
      <form onSubmit={submit} className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <Field label="Email" type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} readOnly={needCode} />
        <Field label="Password" type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} readOnly={needCode} />
        {!needCode && <div className="text-right text-sm"><Link className="font-medium text-brand-500 hover:underline" to="/forgot-password">Forgot password?</Link></div>}
        {needCode && <Field label="Authenticator or recovery code" autoComplete="one-time-code" required autoFocus value={code} onChange={(e) => setCode(e.target.value)} hint="Enter the 6-digit code from your authenticator app" />}
        <Button type="submit" loading={busy} className="w-full">{needCode ? 'Verify and sign in' : 'Sign in'}</Button>
      </form>
      {providers.length > 0 && !needCode && (
        <div className="mt-4 space-y-2 border-t border-ink-700 pt-4">
          {providers.map((p) => <a key={p} href={`/api/v1/auth/oauth/${p}/start`} className="block rounded-lg border border-ink-600 px-3.5 py-2 text-center text-sm text-slate-100 transition-colors hover:bg-ink-800">Continue with {label(p)}</a>)}
        </div>
      )}
    </AccessLayout>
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
    <AccessLayout title="Signing you in" footer={<Link to="/login">Back to sign in</Link>}>
      {error ? <ErrorBanner message={error} /> : <div className="grid place-items-center py-6"><Spinner /></div>}
    </AccessLayout>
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
    <AccessLayout title="Create your account" description="Use your email to get started with Infralio." footer={<>Already registered? <Link to="/login">Sign in</Link></>}>
      <form onSubmit={submit} className="space-y-4">
        {error && <ErrorBanner message={error} />}
        <Field label="Name" required value={name} error={fields.displayName} onChange={(e) => setName(e.target.value)} />
        <Field label="Email" type="email" autoComplete="email" required value={email} error={fields.email} onChange={(e) => setEmail(e.target.value)} />
        <Field label="Password" type="password" autoComplete="new-password" required value={password} error={fields.password} hint="At least 10 characters" onChange={(e) => setPassword(e.target.value)} />
        <Button type="submit" loading={busy} className="w-full">Create account</Button>
      </form>
    </AccessLayout>
  );
}

export function ForgotPasswordPage() {
  const [linkToken, setLinkToken] = useState(() => new URLSearchParams(window.location.hash.slice(1)).get('token') ?? '');
  const [step, setStep] = useState<'request' | 'sent' | 'confirm' | 'done'>(linkToken ? 'confirm' : 'request');
  const [email, setEmail] = useState(''); const [token, setToken] = useState(''); const [pw, setPw] = useState('');
  const [error, setError] = useState<string | null>(null); const [busy, setBusy] = useState(false);
  useLayoutEffect(() => {
    if (linkToken) window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
  }, [linkToken]);
  const run = async (fn: () => Promise<void>) => { setBusy(true); setError(null); try { await fn(); } catch (e) { setError(errMsg(e)); } finally { setBusy(false); } };
  const requestAnother = () => { setLinkToken(''); setToken(''); setPw(''); setError(null); setStep('request'); };
  return (
    <AccessLayout title="Reset password" footer={<Link to="/login">Back to sign in</Link>}>
      {error && <div className="mb-4"><ErrorBanner message={error} /></div>}
      {step === 'request' && (
        <>
          <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); void run(async () => { await api('/auth/password-reset/request', { method: 'POST', body: { email }, auth: false }); setStep('sent'); }); }}>
            <Field label="Email" type="email" autoComplete="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
            <Button type="submit" loading={busy} className="w-full">Send reset link</Button>
          </form>
          <Button variant="ghost" className="mt-3" disabled={busy} onClick={() => setStep('confirm')}>I have a reset token</Button>
        </>
      )}
      {step === 'sent' && (
        <div className="space-y-3">
          <p role="status" className="text-sm text-slate-300">If an account exists for that email, a reset link will arrive shortly. Open it within 30 minutes.</p>
          <Button variant="ghost" onClick={requestAnother}>Request another link</Button>
        </div>
      )}
      {step === 'confirm' && (
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); void run(async () => { await api('/auth/password-reset/confirm', { method: 'POST', body: { token: linkToken || token.trim(), newPassword: pw }, auth: false }); setPw(''); setToken(''); setLinkToken(''); setStep('done'); }); }}>
          {!linkToken && <Field label="Reset token" required value={token} onChange={(e) => setToken(e.target.value)} />}
          <Field label="New password" type="password" autoComplete="new-password" required minLength={10} maxLength={128} hint="At least 10 characters" value={pw} onChange={(e) => setPw(e.target.value)} />
          <Button type="submit" loading={busy} className="w-full">Set new password</Button>
          <Button type="button" variant="ghost" disabled={busy} onClick={requestAnother}>Request another link</Button>
        </form>
      )}
      {step === 'done' && <p role="status" className="text-sm text-good">Password updated. You can sign in with your new password.</p>}
    </AccessLayout>
  );
}
