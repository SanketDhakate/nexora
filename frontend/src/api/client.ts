import type { AuthResponse } from './types';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fieldErrors?: Record<string, string>) {
    super(message);
  }
}

const REFRESH_KEY = 'infralio.refreshToken';
const SESSION_LOCK = 'infralio.session';
let accessToken: string | null = null;
let sessionVersion = 0;
let refreshing: Promise<boolean> | null = null;
let onSessionExpired: () => void = () => {};

export const session = {
  getRefreshToken: () => localStorage.getItem(REFRESH_KEY),
  set(auth: AuthResponse) {
    sessionVersion += 1;
    storeAuth(auth);
  },
  clear() {
    sessionVersion += 1;
    accessToken = null;
    localStorage.removeItem(REFRESH_KEY);
  },
  hasAccessToken: () => accessToken !== null,
  getAccessToken: () => accessToken,
  onExpired(fn: () => void) {
    onSessionExpired = fn;
    return () => { if (onSessionExpired === fn) onSessionExpired = () => {}; };
  },
};

function storeAuth(auth: AuthResponse) {
  accessToken = auth.accessToken;
  localStorage.setItem(REFRESH_KEY, auth.refreshToken);
}

async function parseError(res: Response): Promise<ApiError> {
  let body: { code?: string; detail?: string; errors?: Record<string, string> } = {};
  try { body = await res.json(); } catch { /* non-JSON error body */ }
  return new ApiError(res.status, body.code ?? 'HTTP_' + res.status, body.detail ?? res.statusText, body.errors);
}

async function sessionLock<T>(task: () => Promise<T>): Promise<T> {
  // Keep rotating refresh tokens in order across tabs on the same origin.
  return navigator.locks ? navigator.locks.request(SESSION_LOCK, task) : task();
}

async function refresh(): Promise<boolean> {
  const token = session.getRefreshToken();
  if (!token) return false;
  const unavailable = () => new ApiError(503, 'SESSION_UNAVAILABLE', 'Could not restore your session. Check your connection and try again.');
  let res: Response;
  try {
    res = await fetch('/api/v1/auth/refresh', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ refreshToken: token }),
      signal: AbortSignal.timeout(15000),
    });
  } catch {
    throw unavailable();
  }
  if (session.getRefreshToken() !== token) return false;
  if (res.status === 401) {
    session.clear();
    return false;
  }
  if (!res.ok) throw unavailable();

  const auth: AuthResponse | null = await res.json().catch(() => null);
  if (!auth?.accessToken || !auth.refreshToken) throw unavailable();
  if (session.getRefreshToken() !== token) return false;
  storeAuth(auth);
  return true;
}

export function refreshSession(): Promise<boolean> {
  if (refreshing) return refreshing;
  refreshing = sessionLock(refresh).finally(() => { refreshing = null; });
  return refreshing;
}

export function endSession(): Promise<void> {
  return sessionLock(async () => {
    const token = session.getRefreshToken();
    session.clear();
    if (token) await api('/auth/logout', { method: 'POST', body: { refreshToken: token }, auth: false, signal: AbortSignal.timeout(15000) });
  });
}

export async function api<T = void>(path: string, opts: { method?: string; body?: unknown; auth?: boolean; signal?: AbortSignal } = {}): Promise<T> {
  const { method = 'GET', body, auth = true, signal } = opts;
  const form = body instanceof FormData; // the browser sets the multipart Content-Type and boundary itself
  const run = () => fetch('/api/v1' + path, {
    method,
    signal,
    headers: {
      ...(body !== undefined && !form ? { 'Content-Type': 'application/json' } : {}),
      ...(auth && accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
    },
    body: form ? body : body !== undefined ? JSON.stringify(body) : undefined,
  });
  const sentToken = accessToken;
  const sentVersion = sessionVersion;
  let res = await run();
  if (res.status === 401 && auth && sentVersion === sessionVersion) {
    if (accessToken && sentToken !== accessToken) res = await run();
    else if (await refreshSession() && sentVersion === sessionVersion) res = await run();
    if (res.status === 401 && !session.getRefreshToken()) onSessionExpired();
  }
  if (!res.ok) throw await parseError(res);
  if (res.status === 204 || res.headers.get('content-length') === '0') return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}
