import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useEffect, useMemo, useRef, useState } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import * as DropdownMenu from '@radix-ui/react-dropdown-menu';
import * as Tooltip from '@radix-ui/react-tooltip';
import {
  LayoutGrid, FolderClosed, Database, Shuffle, ShieldCheck, KeySquare, HardDrive, Radio,
  Bell, Workflow, Rocket, Activity, Sparkles, Plug, Users, CreditCard, Settings as SettingsIcon, Menu, Search,
  LogOut, ChevronsUpDown, Sun, Moon,
} from 'lucide-react';
import { useAuth } from '../auth/AuthContext';
import { useOrg } from '../auth/OrgContext';
import { useTheme } from '../theme/ThemeContext';
import { cn as cx } from '../lib/cn';
import { Button } from './ui';

const NAV_GROUPS = [
  { label: 'Workspace', items: [
    { to: '/', label: 'Overview', Icon: LayoutGrid },
    { to: '/projects', label: 'Projects', Icon: FolderClosed },
    { to: '/databases', label: 'Databases', Icon: Database },
    { to: '/router', label: 'Smart Router', Icon: Shuffle },
  ] },
  { label: 'Platform', items: [
    { to: '/authentication', label: 'Authentication', Icon: ShieldCheck },
    { to: '/api-management', label: 'API Management', Icon: KeySquare },
    { to: '/storage', label: 'Storage', Icon: HardDrive },
    { to: '/realtime', label: 'Real-Time', Icon: Radio },
    { to: '/notifications', label: 'Notifications', Icon: Bell },
    { to: '/workflows', label: 'Workflows', Icon: Workflow },
    { to: '/deployments', label: 'Deployments', Icon: Rocket },
    { to: '/monitoring', label: 'Monitoring', Icon: Activity },
    { to: '/ai', label: 'AI Infrastructure', Icon: Sparkles },
    { to: '/integrations', label: 'Integrations', Icon: Plug },
  ] },
  { label: 'Organization', items: [
    { to: '/team', label: 'Team', Icon: Users },
    { to: '/billing', label: 'Billing', Icon: CreditCard },
    { to: '/settings', label: 'Settings', Icon: SettingsIcon },
  ] },
];
const NAV = NAV_GROUPS.flatMap((g) => g.items);
const EASE = [0.22, 1, 0.36, 1] as const;

/** Keyboard-driven jump-to-page palette (⌘K / Ctrl+K, or the header search field). */
function CommandPalette({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const inputRef = useRef<HTMLInputElement>(null);
  const nav = useNavigate();
  const results = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? NAV.filter((n) => n.label.toLowerCase().includes(q)) : NAV;
  }, [query]);

  useEffect(() => { if (open) { setQuery(''); setActive(0); requestAnimationFrame(() => inputRef.current?.focus()); } }, [open]);
  useEffect(() => { setActive(0); }, [query]);

  const go = (to: string) => { nav(to); onClose(); };

  if (!open) return null;
  return (
    <div className="fixed inset-0 z-50 flex items-start justify-center bg-black/60 px-4 pt-[12vh] backdrop-blur-[2px]"
      onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <motion.div role="dialog" aria-modal="true" aria-label="Jump to page"
        initial={{ opacity: 0, y: -6, scale: 0.98 }} animate={{ opacity: 1, y: 0, scale: 1 }}
        transition={{ duration: 0.14, ease: EASE }}
        className="surface surface-elevated w-full max-w-md overflow-hidden rounded-xl"
        onKeyDown={(e) => {
          if (e.key === 'Escape') onClose();
          else if (e.key === 'ArrowDown') { e.preventDefault(); setActive((i) => Math.min(i + 1, results.length - 1)); }
          else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((i) => Math.max(i - 1, 0)); }
          else if (e.key === 'Enter' && results[active]) { e.preventDefault(); go(results[active].to); }
        }}>
        <div className="flex items-center gap-2.5 border-b border-ink-700 px-4 py-3">
          <Search size={15} strokeWidth={1.5} className="shrink-0 text-slate-500" />
          <input ref={inputRef} value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Jump to a page…"
            aria-label="Jump to a page" className="w-full bg-transparent text-sm text-slate-100 placeholder-slate-500 outline-none" />
          <kbd className="shrink-0 rounded border border-ink-600 bg-ink-900 px-1.5 py-0.5 text-[10px] text-slate-500">Esc</kbd>
        </div>
        <div role="listbox" className="max-h-72 overflow-y-auto p-1.5">
          {results.length === 0 && <p className="px-3 py-6 text-center text-sm text-slate-500">No pages match "{query}".</p>}
          {results.map((n, i) => (
            <button key={n.to} type="button" role="option" aria-selected={i === active} onClick={() => go(n.to)} onMouseEnter={() => setActive(i)}
              className={cx('flex w-full items-center gap-2.5 rounded-lg px-3 py-2 text-left text-sm transition-colors', i === active ? 'bg-brand-100 text-slate-50' : 'text-slate-300')}>
              <n.Icon size={15} strokeWidth={1.5} className={i === active ? 'text-brand-500' : 'text-slate-500'} />{n.label}
            </button>
          ))}
        </div>
      </motion.div>
    </div>
  );
}

export function AppShell() {
  const { user, logout } = useAuth();
  const { orgs, current, select } = useOrg();
  const { theme, toggleTheme } = useTheme();
  const [open, setOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const location = useLocation();
  const nav = useNavigate();
  const activePage = NAV.find((n) => (n.to === '/' ? location.pathname === '/' : location.pathname.startsWith(n.to)));
  const initial = (user?.displayName || user?.email || '?').slice(0, 1).toUpperCase();

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); setPaletteOpen((v) => !v); }
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);

  return (
    <Tooltip.Provider delayDuration={300}>
    <div className="flex min-h-screen bg-ink-950">
      <aside className={`${open ? 'translate-x-0' : '-translate-x-full'} fixed inset-y-0 left-0 z-40 flex w-64 flex-col border-r border-ink-700 bg-ink-900 transition-transform duration-200 md:static md:translate-x-0`}>
        <div className="flex items-center gap-2.5 px-5 py-5">
          <span className="grid h-6 w-6 place-items-center rounded-md bg-gradient-to-br from-signature-from to-signature-to text-xs font-semibold text-btn-text">N</span>
          <span className="text-sm font-semibold tracking-tight text-slate-50">NEXORA</span>
        </div>
        <div className="px-3 pb-3">
          <label htmlFor="org-switch" className="sr-only">Organization</label>
          <select id="org-switch" value={current?.id ?? ''} onChange={(e) => select(e.target.value)}
            className="w-full rounded-lg border border-ink-600 bg-ink-800 px-2.5 py-2 text-sm text-slate-200">
            {orgs.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
          </select>
        </div>
        <nav aria-label="Main" className="flex-1 space-y-4 overflow-y-auto px-3 pb-4">
          {NAV_GROUPS.map((group) => (
            <div key={group.label}>
              <p className="mb-1 px-2.5 text-[11px] font-semibold uppercase tracking-wide text-slate-600">{group.label}</p>
              <div className="space-y-0.5">
                {group.items.map(({ to, label, Icon }) => (
                  <NavLink key={to} to={to} end={to === '/'} onClick={() => setOpen(false)}
                    className="relative block rounded-lg px-2.5 py-[7px] text-sm">
                    {({ isActive }) => (
                      <>
                        {isActive && (
                          <motion.span layoutId="nav-active" className="absolute inset-0 rounded-lg bg-brand-100"
                            transition={{ duration: 0.18, ease: EASE }} />
                        )}
                        <span className={`relative z-10 flex items-center gap-2.5 transition-colors ${isActive ? 'font-medium text-brand-500' : 'text-slate-500 hover:text-slate-200'}`}>
                          <Icon size={16} strokeWidth={1.5} className={isActive ? 'text-brand-500' : 'text-slate-400'} />{label}
                        </span>
                      </>
                    )}
                  </NavLink>
                ))}
              </div>
            </div>
          ))}
        </nav>
        <div className="border-t border-ink-700 p-3">
          <DropdownMenu.Root>
            <DropdownMenu.Trigger asChild>
              <button className="flex w-full items-center gap-2.5 rounded-lg p-1.5 text-left transition-colors hover:bg-ink-800">
                <span className="grid h-7 w-7 shrink-0 place-items-center rounded-full bg-gradient-to-br from-signature-from to-signature-to text-xs font-medium text-btn-text">{initial}</span>
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-xs font-medium text-slate-300" title={user?.email}>{user?.displayName}</span>
                  <span className="block truncate text-xs text-slate-500">{user?.email}</span>
                </span>
                <ChevronsUpDown size={14} strokeWidth={1.5} className="shrink-0 text-slate-500" />
              </button>
            </DropdownMenu.Trigger>
            <DropdownMenu.Portal>
              <DropdownMenu.Content asChild side="top" align="start" sideOffset={8} className="z-50 w-56">
                <motion.div initial={{ opacity: 0, y: 4, scale: 0.98 }} animate={{ opacity: 1, y: 0, scale: 1 }} transition={{ duration: 0.12, ease: EASE }}
                  className="surface surface-elevated rounded-xl p-1.5">
                  <DropdownMenu.Item onSelect={() => nav('/settings')} className="flex cursor-pointer items-center gap-2 rounded-lg px-2.5 py-2 text-sm text-slate-300 outline-none transition-colors hover:bg-ink-800 hover:text-slate-100">
                    <SettingsIcon size={15} strokeWidth={1.5} />Settings
                  </DropdownMenu.Item>
                  <DropdownMenu.Separator className="my-1 h-px bg-ink-700" />
                  <DropdownMenu.Item onSelect={() => void logout()} className="flex cursor-pointer items-center gap-2 rounded-lg px-2.5 py-2 text-sm text-bad outline-none transition-colors hover:bg-bad/10">
                    <LogOut size={15} strokeWidth={1.5} />Sign out
                  </DropdownMenu.Item>
                </motion.div>
              </DropdownMenu.Content>
            </DropdownMenu.Portal>
          </DropdownMenu.Root>
        </div>
      </aside>
      {open && <div className="fixed inset-0 z-30 bg-black/60 md:hidden" onClick={() => setOpen(false)} aria-hidden />}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-20 flex items-center gap-3 border-b border-ink-700 bg-ink-950/85 px-4 py-3 backdrop-blur-md md:px-6">
          <Button variant="ghost" aria-label="Open navigation" className="md:hidden" onClick={() => setOpen(true)}><Menu size={18} strokeWidth={1.5} /></Button>
          <span className="text-sm font-semibold text-slate-300 md:hidden">NEXORA</span>
          <nav aria-label="Breadcrumb" className="hidden text-sm text-slate-500 md:block">
            <span>{current?.name}</span><span className="mx-2 text-slate-700">/</span>
            <span className="font-medium text-slate-100">{activePage?.label ?? ''}</span>
          </nav>
          <button type="button" onClick={() => setPaletteOpen(true)} aria-label="Jump to a page"
            className="ml-auto hidden max-w-xs flex-1 items-center gap-2 rounded-lg border border-ink-600 bg-ink-800 px-3 py-1.5 text-sm text-slate-500 transition-colors hover:border-ink-700 hover:text-slate-300 md:flex">
            <Search size={14} strokeWidth={1.5} /><span>Search</span><kbd className="ml-auto rounded border border-ink-600 bg-ink-900 px-1.5 py-0.5 text-[10px] text-slate-500">⌘K</kbd>
          </button>
          <Tooltip.Root>
            <Tooltip.Trigger asChild>
              <button aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'} onClick={toggleTheme}
                className="grid h-8 w-8 shrink-0 place-items-center rounded-lg text-slate-500 transition-colors hover:bg-ink-800 hover:text-slate-100">
                {theme === 'dark' ? <Sun size={16} strokeWidth={1.5} /> : <Moon size={16} strokeWidth={1.5} />}
              </button>
            </Tooltip.Trigger>
            <Tooltip.Portal>
              <Tooltip.Content sideOffset={6} className="z-50 rounded-md border border-ink-700 bg-ink-800 px-2 py-1 text-xs text-slate-100 shadow-lg">
                {theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}<Tooltip.Arrow className="fill-ink-800" />
              </Tooltip.Content>
            </Tooltip.Portal>
          </Tooltip.Root>
          <Tooltip.Root>
            <Tooltip.Trigger asChild>
              <button aria-label="Notifications" onClick={() => nav('/notifications')}
                className="grid h-8 w-8 shrink-0 place-items-center rounded-lg text-slate-500 transition-colors hover:bg-ink-800 hover:text-slate-100">
                <Bell size={16} strokeWidth={1.5} />
              </button>
            </Tooltip.Trigger>
            <Tooltip.Portal>
              <Tooltip.Content sideOffset={6} className="z-50 rounded-md border border-ink-700 bg-ink-800 px-2 py-1 text-xs text-slate-100 shadow-lg">
                Notifications<Tooltip.Arrow className="fill-ink-800" />
              </Tooltip.Content>
            </Tooltip.Portal>
          </Tooltip.Root>
        </header>
        <main className="mx-auto w-full max-w-6xl flex-1 px-6 py-8">
          <AnimatePresence mode="wait">
            <motion.div key={location.pathname}
              initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }}
              transition={{ duration: 0.16, ease: EASE }}>
              <Outlet />
            </motion.div>
          </AnimatePresence>
        </main>
      </div>
      <AnimatePresence>{paletteOpen && <CommandPalette open={paletteOpen} onClose={() => setPaletteOpen(false)} />}</AnimatePresence>
    </div>
    </Tooltip.Provider>
  );
}
