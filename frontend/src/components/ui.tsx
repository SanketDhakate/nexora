import { createContext, useRef, useState, type ButtonHTMLAttributes, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from 'react';
import { motion } from 'motion/react';
import * as Dialog from '@radix-ui/react-dialog';
import { cn as cx } from '../lib/cn';

const EASE = [0.22, 1, 0.36, 1] as const;

type ButtonProps = Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'onDrag' | 'onDragStart' | 'onDragEnd' | 'onAnimationStart' | 'onAnimationEnd' | 'onAnimationIteration'>
  & { variant?: 'primary' | 'secondary' | 'accent' | 'danger' | 'ghost'; loading?: boolean };

export function Button({ variant = 'primary', loading, className, children, disabled, ...rest }: ButtonProps) {
  const styles = {
    primary: 'bg-btn-bg text-btn-text hover:bg-btn-hover',
    secondary: 'bg-ink-900 text-slate-100 border border-ink-700 hover:bg-ink-800',
    accent: 'bg-btn-bg text-btn-text hover:bg-btn-hover',
    danger: 'bg-danger-button text-white hover:brightness-110',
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
    <section className={cx('console-card surface rounded-xl', className)}>
      {(title || action) && (
        <header className="flex flex-wrap items-center justify-between gap-3 border-b border-ink-700 px-5 py-3.5">
          <h2 className="text-sm font-semibold text-slate-100">{title}</h2>{action}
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

export function Field({ label, error, hint, className, ...rest }: InputHTMLAttributes<HTMLInputElement> & { label: string; error?: string; hint?: string }) {
  const id = rest.id ?? 'f-' + label.toLowerCase().replace(/\W+/g, '-');
  const message = error || hint;
  const messageId = message ? `${id}-${error ? 'error' : 'hint'}` : undefined;
  const describedBy = [rest['aria-describedby'], messageId].filter(Boolean).join(' ') || undefined;
  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-sm font-medium text-slate-200">{label}</label>
      <input id={id} {...rest} aria-invalid={error ? true : rest['aria-invalid']} aria-describedby={describedBy}
        className={cx('console-form-control w-full rounded-lg border border-ink-600 bg-field px-3 py-2 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60', className)} />
      {message && <p id={messageId} role={error ? 'alert' : undefined} className={cx('mt-1 text-xs', error ? 'text-bad' : 'text-slate-500')}>{message}</p>}
    </div>
  );
}

export function Textarea({ label, error, hint, className, rows = 3, ...rest }: TextareaHTMLAttributes<HTMLTextAreaElement> & { label: string; error?: string; hint?: string }) {
  const id = rest.id ?? 'f-' + label.toLowerCase().replace(/\W+/g, '-');
  const message = error || hint;
  const messageId = message ? `${id}-${error ? 'error' : 'hint'}` : undefined;
  const describedBy = [rest['aria-describedby'], messageId].filter(Boolean).join(' ') || undefined;
  return (
    <div>
      <label htmlFor={id} className="mb-1.5 block text-sm font-medium text-slate-200">{label}</label>
      <textarea id={id} rows={rows} {...rest} aria-invalid={error ? true : rest['aria-invalid']} aria-describedby={describedBy}
        className={cx('console-form-control w-full resize-y rounded-lg border border-ink-600 bg-field px-3 py-2 text-sm text-slate-100 placeholder-slate-500 transition-colors focus:border-brand-500/60', className)} />
      {message && <p id={messageId} role={error ? 'alert' : undefined} className={cx('mt-1 text-xs', error ? 'text-bad' : 'text-slate-500')}>{message}</p>}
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
  return <span className={cx('console-badge rounded-md px-2 py-0.5 text-xs font-medium', tone !== 'neutral' && 'console-status-badge', t)}>{children}</span>;
}

export const ModalMenuContainer = createContext<HTMLDivElement | null>(null);

export function Modal({ title, description, className, scrollClassName, onClose, children, footer }: {
  title: string; description?: string; className?: string; scrollClassName?: string; onClose: () => void; children: ReactNode; footer?: ReactNode;
}) {
  const previousFocus = useRef<HTMLElement | null>(null);
  const [menuContainer, setMenuContainer] = useState<HTMLDivElement | null>(null);
  return (
    <Dialog.Root open onOpenChange={(open) => { if (!open) onClose(); }}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-[2px]">
        <Dialog.Content {...(!description && { 'aria-describedby': undefined })}
          onOpenAutoFocus={() => { previousFocus.current = document.activeElement as HTMLElement | null; }}
          onCloseAutoFocus={(event) => {
            if (previousFocus.current?.isConnected) { event.preventDefault(); previousFocus.current.focus(); }
          }}
          className={cx('console-dialog surface surface-elevated relative w-full max-w-md min-w-0 rounded-2xl', className)}>
          <div className="flex max-h-[calc(100dvh_-_2rem)] flex-col rounded-2xl">
            <div className={cx('console-dialog-scroll min-h-0 flex-1 overflow-y-auto overscroll-contain rounded-t-2xl', scrollClassName)}>
              <div className="console-dialog-heading console-dialog-header mb-5">
                <Dialog.Title className="console-dialog-title text-xl font-semibold tracking-tight text-slate-100">{title}</Dialog.Title>
                {description && <Dialog.Description className="mt-1.5 text-sm text-slate-200">{description}</Dialog.Description>}
              </div>
              <ModalMenuContainer.Provider value={menuContainer}>{children}</ModalMenuContainer.Provider>
            </div>
            {footer && <footer className="shrink-0 rounded-b-2xl border-t border-ink-700 bg-ink-850 px-5 py-3.5 sm:px-6">{footer}</footer>}
          </div>
          <div ref={setMenuContainer} />
        </Dialog.Content>
        </Dialog.Overlay>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

export function ConfirmDialog({ title, message, confirmLabel, onConfirm, onCancel, busy, error }:
  { title: string; message: string; confirmLabel: string; onConfirm: () => void; onCancel: () => void; busy?: boolean; error?: string }) {
  return (
    <Modal title={title} onClose={onCancel}>
      <p className="mb-5 text-sm text-slate-400">{message}</p>
      {error && <div className="mb-4"><ErrorBanner message={error} /></div>}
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
      className="console-page-heading mb-7 flex flex-wrap items-end justify-between gap-3">
      <div><h1 className={cx('text-2xl font-semibold tracking-tight', gradient ? 'text-gradient' : 'text-slate-50')}>{title}</h1>{subtitle && <p className="mt-1.5 text-sm text-slate-500">{subtitle}</p>}</div>
      {action}
    </motion.div>
  );
}
