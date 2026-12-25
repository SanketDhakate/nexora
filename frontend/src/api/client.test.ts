import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, session } from './client';

const json = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status, headers: body === undefined ? {} : { 'content-type': 'application/json' } });
const auth = (a: string, r: string) => ({ accessToken: a, refreshToken: r, expiresInSeconds: 900, user: { id: '1', email: 'a@b.c', displayName: 'A' } });

describe('api client', () => {
  beforeEach(() => { localStorage.clear(); session.clear(); });
  afterEach(() => vi.restoreAllMocks());

  it('sends the bearer token and parses JSON', async () => {
    session.set(auth('tok', 'ref'));
    const f = vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(200, { ok: 1 }));
    expect(await api<{ ok: number }>('/me')).toEqual({ ok: 1 });
    expect((f.mock.calls[0][1]!.headers as Record<string, string>).Authorization).toBe('Bearer tok');
  });

  it('sends FormData as-is so the browser can set the multipart boundary', async () => {
    const f = vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(201, {}));
    const form = new FormData(); form.append('file', new File(['x'], 'x.txt'));
    await api('/storage/objects?key=x.txt', { method: 'POST', body: form, auth: false });
    expect(f.mock.calls[0][1]!.body).toBe(form);
    expect(f.mock.calls[0][1]!.headers).not.toHaveProperty('Content-Type');
  });

  it('turns problem responses into ApiError with field errors', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(400, { code: 'VALIDATION_FAILED', detail: 'bad', errors: { email: 'invalid' } }));
    const err = await api('/x', { method: 'POST', body: {}, auth: false }).catch((e) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect(err.code).toBe('VALIDATION_FAILED');
    expect(err.fieldErrors).toEqual({ email: 'invalid' });
  });

  it('refreshes once on 401 (single-flight) and retries', async () => {
    session.set(auth('old', 'ref1'));
    let refreshCalls = 0;
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.endsWith('/auth/refresh')) { refreshCalls++; return json(200, auth('new', 'ref2')); }
      const h = (init?.headers ?? {}) as Record<string, string>;
      return h.Authorization === 'Bearer new' ? json(200, { ok: true }) : json(401, { code: 'UNAUTHORIZED', detail: 'expired' });
    });
    const [a, b] = await Promise.all([api('/a'), api('/b')]);
    expect(a).toEqual({ ok: true });
    expect(b).toEqual({ ok: true });
    expect(refreshCalls).toBe(1);
    expect(session.getRefreshToken()).toBe('ref2');
  });

  it('signals session expiry when refresh fails', async () => {
    session.set(auth('old', 'ref1'));
    const expired = vi.fn();
    session.onExpired(expired);
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) =>
      String(input).endsWith('/auth/refresh') ? json(401, { code: 'UNAUTHORIZED' }) : json(401, { code: 'UNAUTHORIZED' }));
    await expect(api('/me')).rejects.toBeInstanceOf(ApiError);
    expect(expired).toHaveBeenCalled();
    expect(session.getRefreshToken()).toBeNull();
  });

  it.each(['network', 'service'] as const)('keeps the session on a %s failure and refreshes on retry', async (failure) => {
    session.set(auth('old', 'ref1'));
    const expired = vi.fn();
    const stopListening = session.onExpired(expired);
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(json(401));
    if (failure === 'network') fetch.mockRejectedValueOnce(new TypeError('Failed to fetch'));
    else fetch.mockResolvedValueOnce(json(503));
    fetch.mockResolvedValueOnce(json(401)).mockResolvedValueOnce(json(200, auth('new', 'ref2'))).mockResolvedValueOnce(json(200, { ok: true }));

    await expect(api('/me')).rejects.toMatchObject({ code: 'SESSION_UNAVAILABLE' });
    expect(session.getRefreshToken()).toBe('ref1');
    expect(expired).not.toHaveBeenCalled();
    await expect(api('/me')).resolves.toEqual({ ok: true });
    expect(session.getRefreshToken()).toBe('ref2');
    stopListening();
  });

  it('handles 204 responses', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }));
    expect(await api('/x', { method: 'DELETE', auth: false })).toBeUndefined();
  });
});
