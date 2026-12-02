import type { AuthResponse } from './types';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fieldErrors?: Record<string, string>) {
    super(message);
  }
}

const REFRESH_KEY = 'nexora.refreshToken';
let accessToken: string | null = null;
let refreshing: Promise<boolean> | null = null;
let onSessionExpired: () => void = () => {};

export const session = {
  getRefreshToken: () => localStorage.getItem(REFRESH_KEY),
  set(auth: AuthResponse) {
    accessToken = auth.accessToken;
    localStorage.setItem(REFRESH_KEY, auth.refreshToken);
  },
  clear() {
    accessToken = null;
    localStorage.removeItem(REFRESH_KEY);
  },
  hasAccessToken: () => accessToken !== null,
  getAccessToken: () => accessToken,
  onExpired(fn: () => void) { onSessionExpired = fn; },
};

async function parseError(res: Response): Promise<ApiError> {
  let body: { code?: string; detail?: string; errors?: Record<string, string> } = {};
  try { body = await res.json(); } catch { /* non-JSON error body */ }
  return new ApiError(res.status, body.code ?? 'HTTP_' + res.status, body.detail ?? res.statusText, body.errors);
}

/** Single-flight refresh so parallel 401s don't burn the one-time refresh token twice. */
export function refreshSession(): Promise<boolean> {
  if (refreshing) return refreshing;
  const token = session.getRefreshToken();
  if (!token) return Promise.resolve(false);
  refreshing = fetch('/api/v1/auth/refresh', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ refreshToken: token }),
  })
    .then(async (res) => {
      if (!res.ok) { session.clear(); return false; }
      session.set(await res.json());
      return true;
    })
    .catch(() => false)
    .finally(() => { refreshing = null; });
  return refreshing;
}

export async function api<T = void>(path: string, opts: { method?: string; body?: unknown; auth?: boolean } = {}): Promise<T> {
  const { method = 'GET', body, auth = true } = opts;
  const run = () => fetch('/api/v1' + path, {
    method,
    headers: {
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...(auth && accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  let res = await run();
  if (res.status === 401 && auth) {
    if (await refreshSession()) res = await run();
    else { onSessionExpired(); }
  }
  if (!res.ok) throw await parseError(res);
  if (res.status === 204 || res.headers.get('content-length') === '0') return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}
