import type { ReactNode } from 'react';
import { Brand } from './Brand';

export function AccessLayout({ title, description, children, footer }: {
  title: string; description?: string; children: ReactNode; footer: ReactNode;
}) {
  return (
    <main className="access-layout grid min-h-dvh lg:grid-cols-[minmax(0,5fr)_minmax(0,6fr)]">
      <section aria-labelledby="access-title" className="relative flex min-w-0 flex-col px-6 py-7 sm:px-12 lg:px-14">
        <Brand />
        <div className="access-form mx-auto flex w-full max-w-[26rem] flex-1 flex-col justify-center py-14 sm:py-20">
          <h1 id="access-title" className="text-[2rem] font-semibold leading-[1.1] tracking-[-0.045em] text-slate-50 sm:text-[2.75rem]">{title}</h1>
          {description && <p className="mt-3 text-base text-slate-200">{description}</p>}
          <div className="mt-8">{children}</div>
          <div className="access-footer mt-7 border-t border-ink-700 pt-5 text-sm text-slate-200">{footer}</div>
        </div>
      </section>
      <aside className="access-art relative m-3 ml-0 hidden min-w-0 overflow-hidden rounded-[28px] lg:flex lg:items-end">
        <div className="relative w-full p-10 xl:p-14">
          <p className="max-w-[18ch] text-balance text-[clamp(2.5rem,4.1vw,4.25rem)] font-semibold leading-[1.02] tracking-[-0.055em]">Your infrastructure, in one console.</p>
          <p className="mt-4 max-w-md text-base leading-relaxed text-[#cbd1ef]">Manage databases, APIs, deployments, and team access across your projects.</p>
        </div>
      </aside>
    </main>
  );
}
