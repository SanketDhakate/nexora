import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { session } from '../api/client';
import { AuthProvider } from '../auth/AuthContext';
import { ForgotPasswordPage, LoginPage, OAuthCallbackPage, RegisterPage } from './AuthPages';

/** Routes mocked fetch by URL; every call gets a fresh Response. The login page also asks which OAuth providers exist. */
function mockApi(handlers: Record<string, () => Response>) {
  return vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
    const url = String(input);
    const key = Object.keys(handlers).find((k) => url.includes(k));
    return key ? handlers[key]() : new Response('[]', { status: 200 });
  });
}
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });
const AUTH_OK = { accessToken: 'a', refreshToken: 'r', expiresInSeconds: 900, user: { id: '1', email: 'a@b.co', displayName: 'A' } };

const wrap = (ui: React.ReactElement) => render(<MemoryRouter><AuthProvider>{ui}</AuthProvider></MemoryRouter>);

describe('auth pages', () => {
  beforeEach(() => { localStorage.clear(); session.clear(); });
  afterEach(() => vi.restoreAllMocks());

  it('shows a server error on failed login', async () => {
    mockApi({ '/auth/login': () => json({ code: 'UNAUTHORIZED', detail: 'Invalid email or password' }, 401) });
    wrap(<LoginPage />);
    await userEvent.type(await screen.findByLabelText('Email'), 'a@b.co');
    await userEvent.type(screen.getByLabelText('Password'), 'whatever-123');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password');
  });

  it('stores the refresh token after a successful login', async () => {
    mockApi({ '/auth/login': () => json(AUTH_OK) });
    wrap(<LoginPage />);
    await userEvent.type(await screen.findByLabelText('Email'), 'a@b.co');
    await userEvent.type(screen.getByLabelText('Password'), 'whatever-123');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(session.getRefreshToken()).toBe('r'));
  });

  it('validates password length client-side without calling the API', async () => {
    const f = vi.spyOn(globalThis, 'fetch');
    wrap(<RegisterPage />);
    await userEvent.type(await screen.findByLabelText('Name'), 'Ann');
    await userEvent.type(screen.getByLabelText('Email'), 'ann@b.co');
    const password = screen.getByLabelText('Password');
    expect(password).toHaveAccessibleDescription('At least 10 characters');
    await userEvent.type(password, 'short');
    await userEvent.click(screen.getByRole('button', { name: 'Create account' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('10-128');
    expect(password).toHaveAttribute('aria-invalid', 'true');
    expect(password).toHaveAccessibleDescription('must be 10-128 characters');
    expect(f).not.toHaveBeenCalled();
  });

  it('asks for a second factor when the server requires one, then signs in', async () => {
    let calls = 0;
    const f = mockApi({ '/auth/login': () => (++calls === 1 ? json({ code: 'UNAUTHORIZED', detail: 'MFA_REQUIRED' }, 401) : json(AUTH_OK)) });
    wrap(<LoginPage />);
    await userEvent.type(await screen.findByLabelText('Email'), 'a@b.co');
    await userEvent.type(screen.getByLabelText('Password'), 'whatever-123');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    const code = await screen.findByLabelText('Authenticator or recovery code');
    expect(screen.queryByRole('alert')).toBeNull();   // MFA prompt is not an error
    await userEvent.type(code, '123456');
    await userEvent.click(screen.getByRole('button', { name: 'Verify and sign in' }));
    await waitFor(() => expect(session.getRefreshToken()).toBe('r'));
    const loginCalls = f.mock.calls.filter((c) => String(c[0]).includes('/auth/login'));
    expect(JSON.parse(String((loginCalls[1][1] as RequestInit).body))).toMatchObject({ email: 'a@b.co', totpCode: '123456' });
  });

  it('offers sign-in buttons only for configured OAuth providers', async () => {
    mockApi({ '/auth/oauth/providers': () => json(['github', 'keycloak']) });
    wrap(<LoginPage />);
    expect(await screen.findByRole('link', { name: 'Continue with GitHub' })).toHaveAttribute('href', '/api/v1/auth/oauth/github/start');
    expect(screen.getByRole('link', { name: 'Continue with Single sign-on' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Google/ })).toBeNull();
  });

  it('exchanges the one-time OAuth code and removes it from the URL', async () => {
    window.history.pushState({}, '', '/auth/callback?code=one-time');
    const f = mockApi({ '/auth/oauth/exchange': () => json(AUTH_OK) });
    wrap(<OAuthCallbackPage />);
    await waitFor(() => expect(session.getRefreshToken()).toBe('r'));
    expect(window.location.search).toBe('');
    const call = f.mock.calls.find((c) => String(c[0]).includes('/auth/oauth/exchange'))!;
    expect(JSON.parse(String((call[1] as RequestInit).body))).toEqual({ code: 'one-time' });
  });

  it('shows an error when the OAuth callback has no code', async () => {
    window.history.pushState({}, '', '/auth/callback?error=oauth_failed');
    mockApi({});
    wrap(<OAuthCallbackPage />);
    expect(await screen.findByRole('alert')).toHaveTextContent(/not completed/i);
  });

  it('removes the reset token from the address and accepts a new password from an email link', async () => {
    window.history.replaceState({}, '', '/forgot-password#token=one-time-reset-token');
    const fetch = mockApi({ '/password-reset/confirm': () => new Response(null, { status: 204 }) });
    wrap(<ForgotPasswordPage />);

    expect(window.location.hash).toBe('');
    expect(screen.queryByLabelText('Reset token')).not.toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('New password'), 'replacement-password');
    await userEvent.click(screen.getByRole('button', { name: 'Set new password' }));

    expect(await screen.findByRole('status')).toHaveTextContent('Password updated');
    expect(JSON.parse(String(fetch.mock.calls[0][1]?.body))).toEqual({ token: 'one-time-reset-token', newPassword: 'replacement-password' });
  });
});
