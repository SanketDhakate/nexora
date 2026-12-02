import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api, refreshSession, session } from '../api/client';
import type { AuthResponse, User } from '../api/types';

interface AuthState {
  user: User | null;
  loading: boolean;
  login(email: string, password: string, totpCode?: string): Promise<void>;
  completeOAuth(code: string): Promise<void>;
  register(email: string, password: string, displayName: string): Promise<void>;
  logout(): Promise<void>;
}

const Ctx = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    session.onExpired(() => setUser(null));
    let cancelled = false;
    (async () => {
      if (session.getRefreshToken() && (await refreshSession())) {
        try { const me = await api<User>('/me'); if (!cancelled) setUser(me); } catch { session.clear(); }
      }
      if (!cancelled) setLoading(false);
    })();
    return () => { cancelled = true; };
  }, []);

  const finish = (a: AuthResponse) => { session.set(a); setUser(a.user); };

  const login = useCallback(async (email: string, password: string, totpCode?: string) => {
    finish(await api<AuthResponse>('/auth/login', { method: 'POST', body: { email, password, ...(totpCode ? { totpCode } : {}) }, auth: false }));
  }, []);
  const completeOAuth = useCallback(async (code: string) => {
    finish(await api<AuthResponse>('/auth/oauth/exchange', { method: 'POST', body: { code }, auth: false }));
  }, []);
  const register = useCallback(async (email: string, password: string, displayName: string) => {
    finish(await api<AuthResponse>('/auth/register', { method: 'POST', body: { email, password, displayName }, auth: false }));
  }, []);
  const logout = useCallback(async () => {
    const t = session.getRefreshToken();
    try { if (t) await api('/auth/logout', { method: 'POST', body: { refreshToken: t }, auth: false }); } finally {
      session.clear(); setUser(null);
    }
  }, []);

  const value = useMemo(() => ({ user, loading, login, completeOAuth, register, logout }), [user, loading, login, completeOAuth, register, logout]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAuth() {
  const c = useContext(Ctx);
  if (!c) throw new Error('useAuth outside AuthProvider');
  return c;
}
