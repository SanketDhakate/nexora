import { Layers } from 'lucide-react';

export function Brand({ compact = false }: { compact?: boolean }) {
  return (
    <div className="flex items-center gap-3">
      <span className="brand-mark grid size-9 shrink-0 place-items-center rounded-[11px]">
        <Layers size={19} strokeWidth={2} aria-hidden="true" />
      </span>
      <span className={`text-[15px] font-bold uppercase tracking-[0.16em] text-slate-50 ${compact ? 'md:sr-only' : ''}`}>Infralio</span>
    </div>
  );
}
