import { useEffect, useRef, type ButtonHTMLAttributes, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from 'react';
import { AnimatePresence, motion } from 'motion/react';
import { cn as cx } from '../lib/cn';

const EASE = [0.22, 1, 0.36, 1] as const;

type ButtonProps = Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'onDrag' | 'onDragStart' | 'onDragEnd' | 'onAnimationStart' | 'onAnimationEnd' | 'onAnimationIteration'>
  & { variant?: 'primary' | 'secondary' | 'accent' | 'danger' | 'ghost'; loading?: boolean };

export function Button({ variant = 'primary', loading, className, children, disabled, ...rest }: ButtonProps) {
  const styles = {
    primary: 'bg-btn-bg text-btn-text shadow-[inset_0_1px_0_rgb(255_255_255_/_0.15)] hover:bg-btn-hover',
    secondary: 'bg-ink-900 text-slate-100 border border-ink-700 hover:bg-ink-800',
    accent: 'bg-btn-bg text-btn-text shadow-[inset_0_1px_0_rgb(255_255_255_/_0.15)] hover:bg-btn-hover',
    danger: 'bg-bad text-white hover:brightness-110',
    ghost: 'text-slate-500 hover:bg-ink-800 hover:text-slate-100',
  }[variant];
  return (
    <motion.button {...rest} disabled={disabled || loading} whileTap={disabled || loading ? undefined : { scale: 0.97 }}
      transition={{ duration: 0.12 }}
      className={cx('inline-flex items-center justify-center gap-2 rounded-lg px-3.5 py-2 text-sm font-medium transition-colors duration-150 disabled:opacity-50 disabled:cursor-not-allowed', styles, className)}>
      {loading && <Spinner small />}{children}
    </motion.button>
  );
}

export function Spinner({ small }: { small?: boolean }) {
  return <span role="status" aria-label="Loading"
    className={cx('inline-block animate-spin rounded-full border-2 border-slate-700 border-t-slate-300', small ? 'h-3.5 w-3.5' : 'h-6 w-6')} />;
}

export function Card({ title, action, children, className }: { title?: string; action?: ReactNode; children: ReactNode; className?: string }) {
  return (
    <section className={cx('surface rounded-xl', className)}>
      {(title || action) && (
        <header className="flex items-center justify-between border-b border-ink-700 px-5 py-3.5">
          <h2 className="text-sm font-medium text-slate-100">{title}</h2>{action}
        </header>
      )}
      <div className="p-5">{children}</div>
    </section>
  );
}

export function IconTile({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={cx('grid h-9 w-9 shrink-0 place-items-center rounded-lg border border-ink-700 bg-ink-800 text-slate-500', className)}>{children}</div>;
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cx('skeleton', className)} />;
}

export function Field({ label, error, hint, ...rest }: InputHTMLAttributes<HTMLInputElement> & { label: string; error?: string; hint?: string }) {
  const id = rest.id ?? 'f-' + label.toLowerCase().replace(/\W+/g, '-');
  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-xs font-medium text-slate-500">{label}</label>
      <input id={id} {...rest} aria-invalid={!!error}
        className="w-full rounded-lg border border-ink-600 bg-ink-900 px-3 py-2 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60" />
      {hint && !error && <p className="mt-1 text-xs text-slate-500">{hint}</p>}
      {error && <p role="alert" className="mt-1 text-xs text-bad">{error}</p>}
    </div>
  );
}

export function Textarea({ label, error, hint, rows = 3, ...rest }: TextareaHTMLAttributes<HTMLTextAreaElement> & { label: string; error?: string; hint?: string }) {
  const id = rest.id ?? 'f-' + label.toLowerCase().replace(/\W+/g, '-');
  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-xs font-medium text-slate-500">{label}</label>
      <textarea id={id} rows={rows} {...rest} aria-invalid={!!error}
        className="w-full resize-y rounded-lg border border-ink-600 bg-ink-900 px-3 py-2 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60" />
      {hint && !error && <p className="mt-1 text-xs text-slate-500">{hint}</p>}
      {error && <p role="alert" className="mt-1 text-xs text-bad">{error}</p>}
    </div>
  );
}

export function ErrorBanner({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div role="alert" className="flex items-center justify-between gap-3 rounded-lg border border-bad/25 bg-bad/[0.07] px-4 py-3 text-sm text-bad">
      <span>{message}</span>
      {onRetry && <Button variant="secondary" onClick={onRetry}>Retry</Button>}
    </div>
  );
}

export function EmptyState({ title, body, action, icon }: { title: string; body: string; action?: ReactNode; icon?: ReactNode }) {
  return (
    <div className="flex flex-col items-center gap-2.5 rounded-xl bg-ink-800 px-6 py-10 text-center">
      {icon && <IconTile className="h-9 w-9 border-none bg-ink-900 text-slate-400">{icon}</IconTile>}
      <h3 className="text-sm font-medium text-slate-100">{title}</h3>
      <p className="max-w-md text-sm text-slate-500">{body}</p>
      {action && <div className="mt-1.5">{action}</div>}
    </div>
  );
}

export function Badge({ children, tone = 'neutral' }: { children: ReactNode; tone?: 'neutral' | 'good' | 'warn' | 'bad' }) {
  const t = {
    neutral: 'bg-ink-800 text-slate-400 border border-ink-700',
    good: 'bg-good/10 text-good border border-good/25',
    warn: 'bg-warn/10 text-warn border border-warn/25',
    bad: 'bg-bad/10 text-bad border border-bad/25',
  }[tone];
  return <span className={cx('rounded-md px-2 py-0.5 text-xs font-medium', t)}>{children}</span>;
}

export function Modal({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const prev = document.activeElement as HTMLElement | null;
    ref.current?.querySelector<HTMLElement>('input,button,select,textarea')?.focus();
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    document.addEventListener('keydown', onKey);
    return () => { document.removeEventListener('keydown', onKey); prev?.focus(); };
  }, [onClose]);
  return (
    <AnimatePresence>
      <motion.div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-[2px]"
        initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ duration: 0.16 }}
        onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
        <motion.div ref={ref} role="dialog" aria-modal="true" aria-label={title} className="surface surface-elevated w-full max-w-md rounded-xl p-6"
          initial={{ opacity: 0, y: 8, scale: 0.98 }} animate={{ opacity: 1, y: 0, scale: 1 }} exit={{ opacity: 0, y: 4, scale: 0.98 }}
          transition={{ duration: 0.18, ease: EASE }}>
          <h2 className="mb-4 text-base font-medium text-slate-100">{title}</h2>
          {children}
        </motion.div>
      </motion.div>
    </AnimatePresence>
  );
}

export function ConfirmDialog({ title, message, confirmLabel, onConfirm, onCancel, busy }:
  { title: string; message: string; confirmLabel: string; onConfirm: () => void; onCancel: () => void; busy?: boolean }) {
  return (
    <Modal title={title} onClose={onCancel}>
      <p className="mb-5 text-sm text-slate-400">{message}</p>
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onCancel}>Cancel</Button>
        <Button variant="danger" loading={busy} onClick={onConfirm}>{confirmLabel}</Button>
      </div>
    </Modal>
  );
}

export function PageHeader({ title, subtitle, action, gradient }: { title: string; subtitle?: string; action?: ReactNode; gradient?: boolean }) {
  return (
    <motion.div initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.2, ease: EASE }}
      className="mb-7 flex flex-wrap items-end justify-between gap-3">
      <div><h1 className={cx('text-2xl font-semibold tracking-tight', gradient ? 'text-gradient' : 'text-slate-50')}>{title}</h1>{subtitle && <p className="mt-1.5 text-sm text-slate-500">{subtitle}</p>}</div>
      {action}
    </motion.div>
  );
}
