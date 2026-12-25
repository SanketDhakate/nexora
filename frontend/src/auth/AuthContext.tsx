import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { api, endSession, refreshSession, session } from '../api/client';
import type { AuthResponse, User } from '../api/types';

interface AuthState {
  user: User | null;
  loading: boolean;
  restoreError: string | null;
  retrySession(): void;
  login(email: string, password: string, totpCode?: string): Promise<void>;
  completeOAuth(code: string): Promise<void>;
  register(email: string, password: string, displayName: string): Promise<void>;
  logout(): Promise<void>;
}

const Ctx = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);
  const [restoreError, setRestoreError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const authChange = useRef(0);

  useEffect(() => session.onExpired(() => setUser(null)), []);
  useEffect(() => {
    let cancelled = false;
    const startedAt = authChange.current;
    const isCurrent = () => !cancelled && startedAt === authChange.current;
    (async () => {
      try {
        if (session.getRefreshToken() && await refreshSession()) {
          const me = await api<User>('/me');
          if (isCurrent()) setUser(me);
        }
      } catch {
        if (isCurrent() && session.getRefreshToken()) {
          setRestoreError('Could not restore your session. Check your connection and try again.');
        }
      } finally {
        if (isCurrent()) setLoading(false);
      }
    })();
    return () => { cancelled = true; };
  }, [attempt]);

  const retrySession = useCallback(() => {
    setRestoreError(null);
    setLoading(true);
    setAttempt((value) => value + 1);
  }, []);

  const finish = (a: AuthResponse) => {
    authChange.current += 1;
    session.set(a);
    setUser(a.user);
    setRestoreError(null);
    setLoading(false);
  };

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
    authChange.current += 1;
    try { await endSession(); } catch {
      // The local session is already cleared if the server cannot be reached.
    } finally {
      setUser(null);
      setRestoreError(null);
      setLoading(false);
    }
  }, []);

  const value = useMemo(() => ({ user, loading, restoreError, retrySession, login, completeOAuth, register, logout }),
    [user, loading, restoreError, retrySession, login, completeOAuth, register, logout]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAuth() {
  const c = useContext(Ctx);
  if (!c) throw new Error('useAuth outside AuthProvider');
  return c;
}
