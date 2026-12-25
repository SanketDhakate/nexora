import { NavLink, useLocation, useNavigate, useOutlet } from 'react-router-dom';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import * as Dialog from '@radix-ui/react-dialog';
import * as DropdownMenu from '@radix-ui/react-dropdown-menu';
import * as Tooltip from '@radix-ui/react-tooltip';
import {
  LayoutGrid, FolderClosed, Database, Shuffle, ShieldCheck, KeySquare, HardDrive, Radio,
  Bell, Workflow, Rocket, Activity, Sparkles, Plug, Users, CreditCard, Settings as SettingsIcon, Menu, Search,
  LogOut, ChevronsUpDown, ChevronDown, Sun, Moon, PanelLeftClose, PanelLeftOpen, X, Building2,
} from 'lucide-react';
import { useAuth } from '../auth/AuthContext';
import { useOrg } from '../auth/OrgContext';
import { useTheme } from '../theme/ThemeContext';
import { cn as cx } from '../lib/cn';
import { Button } from './ui';
import { Brand } from './Brand';
import { ChoiceMenu } from './ChoiceMenu';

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
const SIDEBAR_KEY = 'infralio.sidebarCollapsed';

/** Keyboard-driven jump-to-page palette (⌘K / Ctrl+K, or the header search field). */
function CommandPalette({ onClose }: { onClose: () => void }) {
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const listId = useId();
  const previousFocus = useRef<HTMLElement | null>(null);
  const nav = useNavigate();
  const groups = useMemo(() => {
    const terms = query.trim().toLowerCase().split(/\s+/);
    return NAV_GROUPS.map((group) => ({ ...group, items: group.items.filter((item) =>
      terms.every((term) => `${item.label} ${group.label}`.toLowerCase().includes(term)),
    ) })).filter((group) => group.items.length > 0);
  }, [query]);
  const results = groups.flatMap((group) => group.items);
  const activeId = results[active] ? `${listId}-${active}` : undefined;
  useEffect(() => { if (activeId) document.getElementById(activeId)?.scrollIntoView?.({ block: 'nearest' }); }, [activeId]);
  const go = (to: string) => { nav(to); onClose(); };

  return (
    <Dialog.Root open onOpenChange={(isOpen) => { if (!isOpen) onClose(); }}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-50 flex items-start justify-center bg-black/60 px-3 pt-[min(12dvh,7rem)] backdrop-blur-[3px]">
          <Dialog.Content aria-describedby={undefined}
            onOpenAutoFocus={() => { previousFocus.current = document.activeElement as HTMLElement | null; }}
            onCloseAutoFocus={(event) => {
              if (previousFocus.current?.isConnected) { event.preventDefault(); previousFocus.current.focus(); }
            }}
            className="command-palette surface surface-elevated flex max-h-[78dvh] w-full max-w-[35rem] flex-col overflow-hidden rounded-2xl">
            <Dialog.Title className="sr-only">Jump to a page</Dialog.Title>
            <div className="flex shrink-0 items-center gap-3 border-b border-ink-700 p-3 sm:p-4">
              <div className="command-input flex min-w-0 flex-1 items-center gap-3 rounded-xl border border-ink-700 bg-ink-950/50 px-3 py-2.5 focus-within:border-brand-500">
                <Search size={19} strokeWidth={1.7} className="shrink-0 text-brand-500" aria-hidden="true" />
                <input role="combobox" aria-label="Search pages" aria-controls={listId} aria-expanded="true" aria-autocomplete="list" aria-activedescendant={activeId}
                  value={query} onChange={(e) => { setQuery(e.target.value); setActive(0); }} placeholder="Jump to a page…"
                  className="w-full bg-transparent text-base text-slate-100 placeholder-slate-500 focus-visible:ring-0 focus-visible:ring-offset-0"
                  onKeyDown={(e) => {
                    if (e.nativeEvent.isComposing || !results.length) return;
                    if (e.key === 'ArrowDown') { e.preventDefault(); setActive((i) => Math.min(i + 1, results.length - 1)); }
                    else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((i) => Math.max(i - 1, 0)); }
                    else if (e.key === 'Enter') { e.preventDefault(); go(results[active].to); }
                  }} />
              </div>
              <Dialog.Close aria-label="Close quick search" className="grid size-9 shrink-0 place-items-center rounded-lg text-slate-200 hover:bg-ink-800"><X size={17} aria-hidden="true" /></Dialog.Close>
            </div>
            <div id={listId} role="listbox" aria-label="Pages" className="min-h-0 max-h-[24rem] overflow-y-auto p-2 sm:p-3">
              {groups.map((group) => (
                <div key={group.label} role="group" aria-label={group.label} className="pb-2 last:pb-0">
                  <p className="px-2.5 py-1.5 text-xs font-semibold text-slate-500">{group.label}</p>
                  {group.items.map((item) => {
                    const index = results.indexOf(item);
                    return <div key={item.to} id={`${listId}-${index}`} role="option" aria-selected={index === active}
                      onMouseDown={(e) => e.preventDefault()} onClick={() => go(item.to)}
                      className={cx('flex cursor-pointer items-center gap-3 rounded-lg px-2.5 py-2 text-sm text-slate-100', index === active ? 'bg-brand-100 font-semibold' : 'hover:bg-ink-800')}>
                      <span className="grid size-7 place-items-center rounded-lg bg-ink-900 text-brand-500"><item.Icon size={16} strokeWidth={1.7} aria-hidden="true" /></span>
                      {item.label}
                    </div>;
                  })}
                </div>
              ))}
            </div>
            {!results.length && <p role="status" className="px-5 pb-6 pt-2 text-sm text-slate-200">No pages match “{query}”. Try a page or section name.</p>}
            <div className="hidden shrink-0 flex-wrap items-center gap-4 border-t border-ink-700 bg-ink-950/40 px-4 py-3 text-xs text-slate-200 sm:flex">
              <span><kbd className="font-mono">↑ ↓</kbd> Navigate</span><span><kbd className="font-mono">Enter</kbd> Open</span><span className="ml-auto"><kbd className="font-mono">Esc</kbd> Close</span>
            </div>
          </Dialog.Content>
        </Dialog.Overlay>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

export function AppShell() {
  const { user, logout } = useAuth();
  const { orgs, current, select } = useOrg();
  const { theme, toggleTheme } = useTheme();
  const [open, setOpen] = useState(false);
  const [collapsed, setCollapsed] = useState(() => localStorage.getItem(SIDEBAR_KEY) === 'true');
  const [paletteOpen, setPaletteOpen] = useState(false);
  const searchShortcut = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘ K' : 'Ctrl K';
  const location = useLocation();
  const outlet = useOutlet();
  const nav = useNavigate();
  const activePage = NAV.find((n) => (n.to === '/' ? location.pathname === '/' : location.pathname.startsWith(n.to)));
  const initial = (user?.displayName || user?.email || '?').slice(0, 1).toUpperCase();
  const toggleSidebar = () => {
    localStorage.setItem(SIDEBAR_KEY, String(!collapsed));
    setCollapsed(!collapsed);
  };

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); setPaletteOpen((v) => !v); }
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);

  return (
    <Tooltip.Provider delayDuration={300}>
    <div className="console-shell flex min-h-screen bg-ink-950">
      <aside id="console-sidebar" className={cx('console-sidebar fixed inset-y-0 left-0 z-40 flex h-dvh w-60 shrink-0 flex-col border-r border-ink-700 transition-[transform,width] duration-200 motion-reduce:transition-none md:visible md:sticky md:top-0 md:translate-x-0',
        open ? 'visible translate-x-0' : 'invisible -translate-x-full', collapsed && 'md:w-[4.5rem]')}>
        <div className={cx('flex items-center justify-between gap-2 px-4 py-4', collapsed && 'md:flex-col md:px-2')}>
          <Brand compact={collapsed} />
          <button type="button" aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'} aria-controls="sidebar-navigation"
            title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'} onClick={toggleSidebar}
            className="hidden size-8 shrink-0 place-items-center rounded-lg text-slate-200 hover:bg-ink-800 md:grid">
            {collapsed ? <PanelLeftOpen size={17} aria-hidden="true" /> : <PanelLeftClose size={17} aria-hidden="true" />}
          </button>
          <button type="button" aria-label="Close navigation" onClick={() => setOpen(false)}
            className="grid size-8 place-items-center rounded-lg text-slate-200 hover:bg-ink-800 md:hidden"><X size={18} aria-hidden="true" /></button>
        </div>
        <div className="px-3 pb-4">
          <ChoiceMenu label="Organization" value={current?.id ?? ''} onChange={select}
            className={cx('rounded-xl', collapsed && 'md:justify-center md:px-0')}
            choices={orgs.map((org) => ({ value: org.id, label: org.name, icon: <Building2 size={16} /> }))}>
            <Building2 size={17} className="shrink-0 text-brand-500" aria-hidden="true" />
            <span className={cx('min-w-0 flex-1 truncate', collapsed && 'md:sr-only')}>{current?.name}</span>
            <ChevronDown size={15} className={cx('shrink-0 text-slate-200 transition-transform group-data-[state=open]:rotate-180', collapsed && 'md:hidden')} aria-hidden="true" />
          </ChoiceMenu>
        </div>
        <nav id="sidebar-navigation" aria-label="Main" className={cx('flex-1 space-y-4 overflow-y-auto px-3 pb-4', collapsed && 'md:space-y-2 md:px-2 md:[scrollbar-gutter:stable_both-edges]')}>
          {NAV_GROUPS.map((group) => (
            <div key={group.label}>
              <p className={cx('console-nav-section-label mb-1.5 px-2.5 text-xs uppercase text-slate-200', collapsed && 'md:sr-only')}>{group.label}</p>
              <div className="space-y-0.5">
                {group.items.map(({ to, label, Icon }) => (
                  <NavLink key={to} to={to} end={to === '/'} title={collapsed ? label : undefined} onClick={() => setOpen(false)}
                    className={cx('relative block rounded-lg px-2.5 py-[7px] text-sm', collapsed && 'md:px-0 md:py-2')}>
                    {({ isActive }) => (
                      <>
                        {isActive && (
                          <motion.span layoutId="nav-active" className="console-nav-active absolute inset-0 rounded-lg bg-brand-100"
                            transition={{ duration: 0.18, ease: EASE }} />
                        )}
                        <span className={cx('relative z-10 flex items-center gap-2.5 transition-colors', isActive ? 'font-semibold text-brand-500' : 'text-slate-200 hover:text-slate-50', collapsed && 'md:justify-center')}>
                          <Icon size={17} strokeWidth={1.65} className={cx('shrink-0', isActive ? 'text-brand-500' : 'text-slate-200')} aria-hidden="true" />
                          <span className={collapsed ? 'md:sr-only' : undefined}>{label}</span>
                        </span>
                      </>
                    )}
                  </NavLink>
                ))}
              </div>
            </div>
          ))}
        </nav>
        <div className="console-account border-t border-ink-700 p-3">
          <DropdownMenu.Root>
            <DropdownMenu.Trigger asChild>
              <button aria-label={user ? `Account menu for ${user.displayName || user.email}` : 'Account menu'}
                className={cx('flex w-full items-center gap-2.5 rounded-lg p-1.5 text-left transition-colors hover:bg-ink-800', collapsed && 'md:justify-center')}>
                <span className="grid h-7 w-7 shrink-0 place-items-center rounded-full bg-gradient-to-br from-signature-from to-signature-to text-xs font-medium text-btn-text">{initial}</span>
                <span className={cx('min-w-0 flex-1', collapsed && 'md:hidden')}>
                  <span className="block truncate text-xs font-medium text-slate-300" title={user?.email}>{user?.displayName}</span>
                  <span className="block truncate text-xs text-slate-500">{user?.email}</span>
                </span>
                <ChevronsUpDown size={14} strokeWidth={1.5} className={cx('shrink-0 text-slate-500', collapsed && 'md:hidden')} aria-hidden="true" />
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
        <header className="console-header sticky top-0 z-20 flex items-center gap-3 border-b border-ink-700 bg-ink-950/85 px-4 py-3 backdrop-blur-md md:px-6">
          <Button variant="ghost" aria-label="Open navigation" aria-controls="console-sidebar" aria-expanded={open} className="md:hidden" onClick={() => setOpen(true)}><Menu size={18} strokeWidth={1.5} /></Button>
          <span className="text-sm font-semibold uppercase text-slate-300 md:hidden">Infralio</span>
          <nav aria-label="Breadcrumb" className="console-breadcrumb hidden min-w-0 text-sm text-slate-500 md:block">
            <span className="console-breadcrumb-org">{current?.name}</span><span className="console-breadcrumb-separator mx-2 text-slate-700">/</span>
            <span className="shrink-0 font-medium text-slate-100">{activePage?.label ?? ''}</span>
          </nav>
          <button type="button" onClick={() => setPaletteOpen(true)} aria-label="Jump to a page" aria-keyshortcuts="Control+K Meta+K"
            className="console-search ml-auto flex size-9 shrink-0 items-center justify-center gap-2 rounded-lg border border-ink-600 bg-ink-800 text-sm text-slate-200 transition-colors hover:bg-ink-850 hover:text-slate-100 md:h-auto md:w-full md:max-w-xs md:flex-1 md:justify-start md:px-3 md:py-1.5">
            <Search size={16} strokeWidth={1.6} aria-hidden="true" />
            <span className="hidden md:inline">Search pages</span><kbd className="ml-auto hidden rounded border border-ink-600 bg-ink-900 px-1.5 py-0.5 text-xs text-slate-500 md:inline">{searchShortcut}</kbd>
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
        <main className="mx-auto w-full max-w-[86rem] flex-1 px-4 py-6 sm:px-7 lg:px-9 lg:py-8">
          <AnimatePresence mode="wait">
            <motion.div key={location.pathname}
              initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }}
              transition={{ duration: 0.16, ease: EASE }}>
              {outlet}
            </motion.div>
          </AnimatePresence>
        </main>
      </div>
      {paletteOpen && <CommandPalette onClose={() => setPaletteOpen(false)} />}
    </div>
    </Tooltip.Provider>
  );
}
