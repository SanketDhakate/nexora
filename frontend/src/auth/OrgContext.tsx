import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api } from '../api/client';
import type { Org } from '../api/types';

interface OrgState {
  orgs: Org[];
  current: Org | null;
  loading: boolean;
  error: string | null;
  select(id: string): void;
  reload(selectId?: string): Promise<void>;
}
const Ctx = createContext<OrgState | null>(null);
const KEY = 'infralio.currentOrg';

export function OrgProvider({ children }: { children: ReactNode }) {
  const [orgs, setOrgs] = useState<Org[]>([]);
  const [currentId, setCurrentId] = useState<string | null>(localStorage.getItem(KEY));
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const reload = useCallback(async (selectId?: string) => {
    try {
      setError(null);
      const list = await api<Org[]>('/orgs');
      setOrgs(list);
      setCurrentId((prev) => {
        const wanted = selectId ?? prev;
        const next = list.find((o) => o.id === wanted)?.id ?? list[0]?.id ?? null;
        if (next) localStorage.setItem(KEY, next); else localStorage.removeItem(KEY);
        return next;
      });
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load organizations');
    } finally { setLoading(false); }
  }, []);

  useEffect(() => { void reload(); }, [reload]);

  const select = useCallback((id: string) => { localStorage.setItem(KEY, id); setCurrentId(id); }, []);
  const current = orgs.find((o) => o.id === currentId) ?? null;
  const value = useMemo(() => ({ orgs, current, loading, error, select, reload }), [orgs, current, loading, error, select, reload]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useOrg() {
  const c = useContext(Ctx);
  if (!c) throw new Error('useOrg outside OrgProvider');
  return c;
}
