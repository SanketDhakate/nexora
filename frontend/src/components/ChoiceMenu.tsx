import { useContext, type ReactNode } from 'react';
import * as DropdownMenu from '@radix-ui/react-dropdown-menu';
import { Check, ChevronDown } from 'lucide-react';
import { cn } from '../lib/cn';
import { ModalMenuContainer } from './ui';

export interface Choice {
  value: string;
  label: string;
  description?: string;
  icon?: ReactNode;
}

export const timeWindows = [
  { value: '1', label: 'Last hour' },
  { value: '24', label: 'Last 24 hours' },
  { value: '168', label: 'Last 7 days' },
  { value: '720', label: 'Last 30 days' },
];

interface ChoiceMenuProps {
  label: string;
  value: string;
  choices: Choice[];
  onChange: (value: string) => void;
  children?: ReactNode;
  className?: string;
  align?: 'start' | 'end';
  disabled?: boolean;
}

export function ChoiceField({ label, ...props }: ChoiceMenuProps) {
  return (
    <div className="min-w-0">
      <p className="mb-1.5 text-sm font-medium text-slate-200">{label}</p>
      <ChoiceMenu label={label} {...props} />
    </div>
  );
}

export function ChoiceMenu({ label, value, choices, onChange, children, className, align = 'start', disabled }: ChoiceMenuProps) {
  const container = useContext(ModalMenuContainer);
  const selected = choices.find((choice) => choice.value === value);
  return (
    <DropdownMenu.Root modal={!container}>
      <DropdownMenu.Trigger type="button" disabled={disabled} aria-label={selected ? `${label}: ${selected.label}` : label}
        className={cn('console-choice-trigger group flex min-h-10 w-full min-w-0 items-center gap-2 rounded-lg border border-ink-600 bg-field px-3 text-left text-sm font-medium text-slate-100 hover:bg-ink-800 disabled:cursor-not-allowed disabled:opacity-60 data-[state=open]:border-brand-500', className)}>
        {children ?? <>
          {selected?.icon && <span className="shrink-0 text-brand-500" aria-hidden="true">{selected.icon}</span>}
          <span className="min-w-0 flex-1 truncate">{selected?.label ?? label}</span>
          <ChevronDown size={16} className="shrink-0 text-slate-500 transition-transform group-data-[state=open]:rotate-180" aria-hidden="true" />
        </>}
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal container={container}>
        <DropdownMenu.Content align={align} sideOffset={6} collisionPadding={12}
          className="console-choice-menu surface surface-elevated z-[60] max-h-[var(--radix-dropdown-menu-content-available-height)] w-[var(--radix-dropdown-menu-trigger-width)] min-w-[min(13rem,calc(100vw_-_1.5rem))] max-w-[calc(100vw_-_1.5rem)] overflow-y-auto rounded-xl p-1.5">
          <DropdownMenu.RadioGroup value={value} onValueChange={onChange} aria-label={label}>
            {choices.map((choice) => (
              <DropdownMenu.RadioItem key={choice.value} value={choice.value} textValue={choice.label}
                className="flex min-h-10 cursor-default select-none items-center gap-2.5 rounded-lg px-2.5 py-2 text-sm text-slate-100 outline-none data-[highlighted]:bg-ink-800 data-[state=checked]:text-brand-500">
                {choice.icon && <span className="shrink-0" aria-hidden="true">{choice.icon}</span>}
                <span className="min-w-0 flex-1">
                  <span className="block break-words font-medium">{choice.label}</span>
                  {choice.description && <span className="mt-0.5 block text-xs text-slate-200">{choice.description}</span>}
                </span>
                <span className="grid size-4 shrink-0 place-items-center" aria-hidden="true">
                  <DropdownMenu.ItemIndicator><Check size={15} strokeWidth={2} /></DropdownMenu.ItemIndicator>
                </span>
              </DropdownMenu.RadioItem>
            ))}
          </DropdownMenu.RadioGroup>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
