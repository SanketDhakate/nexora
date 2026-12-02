import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field, Modal } from '../components/ui';
import { Json, ProjectScope, SecretModal, Section, Select, Table, TextArea, fmtDate, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

type StepType = 'log' | 'delay' | 'http' | 'notify' | 'db' | 'event';
interface Step { type: StepType; [k: string]: unknown }
interface Workflow { id: string; name: string; definition: { steps: Step[] }; triggerType: string; cron: string | null; eventName: string | null; retryMax: number; retryBackoffSeconds: number; enabled: boolean; nextRunAt: string | null; hasWebhookToken: boolean }
interface Exec { id: string; status: string; attempt: number; triggerSource: string; error: string | null; createdAt: string; startedAt: string | null; finishedAt: string | null }
interface ExecDetail extends Exec { triggerPayload: unknown; steps: { index: number; type: string; status: string; output: string | null; durationMs: number }[] }

const DEFAULTS: Record<StepType, Step> = {
  log: { type: 'log', message: 'Hello {{trigger.name}}' }, delay: { type: 'delay', seconds: 1 },
  http: { type: 'http', method: 'POST', url: 'https://example.com/hook', body: '{"id":"{{trigger.id}}"}' },
  notify: { type: 'notify', channel: 'EMAIL', to: '{{trigger.email}}', subject: 'Hi', body: 'Hello from NEXORA' },
  db: { type: 'db', target: 'users', operation: 'SELECT', limit: 10 }, event: { type: 'event', name: 'workflow.done'.replace('workflow.', 'custom.'), payload: {} },
};
const statusTone = (s: string) => (s === 'SUCCEEDED' ? 'good' : s === 'FAILED' ? 'bad' : 'warn') as 'good' | 'bad' | 'warn';

export function WorkflowsPage() {
  return <ProjectScope title="Workflows" subtitle="Automations triggered manually, on a schedule, by webhook or by events — with retries and full run history.">{(s) => <Inner s={s} />}</ProjectScope>;
}

function Inner({ s }: { s: Scope }) {
  const q = useAsync(() => api<Workflow[]>(`${s.base}/workflows`), [s.base]);
  const [edit, setEdit] = useState<Workflow | 'new' | null>(null);
  const [view, setView] = useState<Workflow | null>(null);
  const [del, setDel] = useState<Workflow | null>(null);
  const [secret, setSecret] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null); const [note, setNote] = useState<string | null>(null);
  const canWrite = atLeast(s.role, 'DEVELOPER');

  const run = async (w: Workflow) => { setErr(null); setNote(null); try { await api(`${s.base}/workflows/${w.id}/run`, { method: 'POST', body: {} }); setNote(`"${w.name}" queued.`); setView(w); } catch (e) { setErr(errMsg(e)); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/workflows/${del.id}`, { method: 'DELETE' }); setDel(null); if (view?.id === del.id) setView(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  const rotate = async (w: Workflow) => { try { const r = await api<{ webhookPath: string }>(`${s.base}/workflows/${w.id}/webhook-token`, { method: 'POST' }); setSecret(location.origin + r.webhookPath); } catch (e) { setErr(errMsg(e)); } };

  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}{note && <p className="mb-3 text-sm text-good">{note}</p>}
      <Section title="Workflows" state={q} action={canWrite && <Button onClick={() => setEdit('new')}>New workflow</Button>}>
        {(q.data ?? []).length === 0 ? <EmptyState title="No workflows yet" body="Chain steps like HTTP calls, notifications, database reads and custom events. Reference data with {{trigger.field}} and {{steps.0.field}}." action={canWrite ? <Button onClick={() => setEdit('new')}>New workflow</Button> : undefined} /> :
          <Table rows={q.data ?? []} rowKey={(w) => w.id} columns={[
            { header: 'Name', render: (w) => <button className="text-brand-600 hover:underline" onClick={() => setView(w)}>{w.name}</button> },
            { header: 'Trigger', render: (w) => <span className="text-xs">{w.triggerType}{w.cron ? ` · ${w.cron}` : ''}{w.eventName ? ` · ${w.eventName}` : ''}</span> },
            { header: 'Steps', render: (w) => w.definition.steps.length }, { header: 'Retries', render: (w) => w.retryMax },
            { header: 'Next run', render: (w) => fmtDate(w.nextRunAt) }, { header: 'State', render: (w) => <Badge tone={w.enabled ? 'good' : 'neutral'}>{w.enabled ? 'enabled' : 'disabled'}</Badge> },
            { header: '', className: 'text-right', render: (w) => canWrite && <span className="flex justify-end gap-1"><Button variant="secondary" onClick={() => void run(w)} disabled={!w.enabled}>Run</Button>{w.triggerType === 'WEBHOOK' && <Button variant="ghost" onClick={() => void rotate(w)}>New URL</Button>}<Button variant="ghost" onClick={() => setEdit(w)}>Edit</Button><Button variant="ghost" onClick={() => setDel(w)}>Delete</Button></span> },
          ]} />}
      </Section>
      {view && <Runs s={s} wf={view} onClose={() => setView(null)} />}
      {edit && <Editor s={s} wf={edit === 'new' ? null : edit} onClose={() => setEdit(null)} onDone={async (token) => { setEdit(null); if (token) setSecret(token); await q.reload(); }} />}
      {secret && <SecretModal title="Webhook trigger URL" secret={secret} note="POST JSON to this URL to start the workflow; the body is available as {{trigger.body.…}}. The token is shown once — use “New URL” to rotate." onClose={() => setSecret(null)} />}
      {del && <ConfirmDialog title="Delete workflow" message={`Delete "${del.name}" and its run history?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Editor({ s, wf, onClose, onDone }: { s: Scope; wf: Workflow | null; onClose: () => void; onDone: (webhookUrl?: string) => Promise<void> }) {
  const [name, setName] = useState(wf?.name ?? ''); const [trigger, setTrigger] = useState(wf?.triggerType ?? 'MANUAL');
  const [cron, setCron] = useState(wf?.cron ?? '0 */5 * * * *'); const [eventName, setEventName] = useState(wf?.eventName ?? '');
  const [retryMax, setRetryMax] = useState(String(wf?.retryMax ?? 0)); const [backoff, setBackoff] = useState(String(wf?.retryBackoffSeconds ?? 30));
  const [enabled, setEnabled] = useState(wf?.enabled ?? true);
  const [steps, setSteps] = useState<Step[]>(wf?.definition.steps ?? [{ ...DEFAULTS.log }]);
  const [raw, setRaw] = useState(false); const [rawText, setRawText] = useState('');
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);

  const patch = (i: number, k: string, v: unknown) => setSteps((st) => st.map((x, j) => (j === i ? { ...x, [k]: v } : x)));
  const move = (i: number, d: number) => setSteps((st) => { const n = [...st]; const j = i + d; if (j < 0 || j >= n.length) return st; [n[i], n[j]] = [n[j], n[i]]; return n; });
  const toggleRaw = () => { if (!raw) setRawText(JSON.stringify({ steps }, null, 2)); else { try { setSteps(JSON.parse(rawText).steps ?? []); } catch { setErr('Invalid JSON'); return; } } setRaw(!raw); };

  const submit = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null);
    try {
      const definition = raw ? JSON.parse(rawText) : { steps };
      const body = { name, definition, triggerType: trigger, cron: trigger === 'SCHEDULE' ? cron : null, eventName: trigger === 'EVENT' ? eventName : null, retryMax: Number(retryMax), retryBackoffSeconds: Number(backoff), enabled };
      const r = await api<{ webhookPath?: string }>(wf ? `${s.base}/workflows/${wf.id}` : `${s.base}/workflows`, { method: wf ? 'PUT' : 'POST', body });
      await onDone(r.webhookPath ? location.origin + r.webhookPath : undefined);
    } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };

  return (
    <Modal title={wf ? 'Edit workflow' : 'New workflow'} onClose={onClose}>
      <form onSubmit={submit} className="max-h-[70vh] space-y-3 overflow-y-auto pr-1">
        <Field label="Name" value={name} onChange={(e) => setName(e.target.value)} required />
        <div className="grid grid-cols-2 gap-3">
          <Select label="Trigger" value={trigger} onChange={(e) => setTrigger(e.target.value)}><option>MANUAL</option><option>SCHEDULE</option><option>WEBHOOK</option><option>EVENT</option></Select>
          {trigger === 'SCHEDULE' && <Field label="Cron (sec min hour day month weekday)" value={cron} onChange={(e) => setCron(e.target.value)} hint="UTC, minimum 1 minute" />}
          {trigger === 'EVENT' && <Field label="Event name" value={eventName} onChange={(e) => setEventName(e.target.value)} placeholder="order.created" />}
        </div>
        <div className="grid grid-cols-3 gap-3"><Field label="Retries" type="number" min={0} max={10} value={retryMax} onChange={(e) => setRetryMax(e.target.value)} /><Field label="Backoff (s)" type="number" min={1} value={backoff} onChange={(e) => setBackoff(e.target.value)} /><label className="mt-6 flex items-center gap-2 text-sm text-slate-300"><input type="checkbox" checked={enabled} onChange={(e) => setEnabled(e.target.checked)} /> Enabled</label></div>
        <div className="flex items-center justify-between"><p className="text-sm font-medium text-slate-200">Steps</p><Button type="button" variant="ghost" onClick={toggleRaw}>{raw ? 'Visual editor' : 'Edit as JSON'}</Button></div>
        {raw ? <TextArea label="Definition" mono rows={14} value={rawText} onChange={(e) => setRawText(e.target.value)} /> : (
          <>
            {steps.map((st, i) => (
              <div key={i} className="rounded-xl border border-ink-600 p-3">
                <div className="mb-2 flex items-center justify-between"><span className="text-xs font-semibold text-slate-300">{i}. {st.type}</span>
                  <span className="flex gap-1"><Button type="button" variant="ghost" onClick={() => move(i, -1)} aria-label="Move up">↑</Button><Button type="button" variant="ghost" onClick={() => move(i, 1)} aria-label="Move down">↓</Button><Button type="button" variant="ghost" onClick={() => setSteps(steps.filter((_, j) => j !== i))}>Remove</Button></span></div>
                <StepFields step={st} onChange={(k, v) => patch(i, k, v)} />
              </div>
            ))}
            <div className="flex flex-wrap gap-2">{(Object.keys(DEFAULTS) as StepType[]).map((t) => <Button key={t} type="button" variant="secondary" onClick={() => setSteps([...steps, { ...DEFAULTS[t] }])}>+ {t}</Button>)}</div>
          </>
        )}
        {err && <ErrorBanner message={err} />}
        <div className="flex justify-end gap-2"><Button type="button" variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" loading={busy}>Save</Button></div>
      </form>
    </Modal>
  );
}

function StepFields({ step, onChange }: { step: Step; onChange: (k: string, v: unknown) => void }) {
  const t = (k: string, label: string, hint?: string) => <Field label={label} hint={hint} value={String(step[k] ?? '')} onChange={(e) => onChange(k, e.target.value)} />;
  switch (step.type) {
    case 'log': return t('message', 'Message');
    case 'delay': return <Field label="Seconds (0–60)" type="number" min={0} max={60} value={String(step.seconds ?? 0)} onChange={(e) => onChange('seconds', Number(e.target.value))} />;
    case 'http': return <div className="space-y-2"><div className="grid grid-cols-4 gap-2"><Select label="Method" value={String(step.method ?? 'GET')} onChange={(e) => onChange('method', e.target.value)}>{['GET', 'POST', 'PUT', 'PATCH', 'DELETE'].map((m) => <option key={m}>{m}</option>)}</Select><div className="col-span-3">{t('url', 'URL', 'Private and loopback addresses are blocked')}</div></div><TextArea label="Body" mono rows={2} value={String(step.body ?? '')} onChange={(e) => onChange('body', e.target.value)} /></div>;
    case 'notify': return <div className="space-y-2"><div className="grid grid-cols-3 gap-2"><Select label="Channel" value={String(step.channel ?? 'EMAIL')} onChange={(e) => onChange('channel', e.target.value)}><option>EMAIL</option><option>SMS</option><option>PUSH</option></Select><div className="col-span-2">{t('to', 'To')}</div></div>{t('subject', 'Subject')}<TextArea label="Body" rows={2} value={String(step.body ?? '')} onChange={(e) => onChange('body', e.target.value)} /></div>;
    case 'db': return <div className="grid grid-cols-3 gap-2">{t('target', 'Target')}<Select label="Operation" value={String(step.operation ?? 'SELECT')} onChange={(e) => onChange('operation', e.target.value)}><option>SELECT</option><option>INSERT</option><option>UPDATE</option><option>DELETE</option></Select><Field label="Limit" type="number" value={String(step.limit ?? 10)} onChange={(e) => onChange('limit', Number(e.target.value))} /></div>;
    case 'event': return t('name', 'Event name', 'e.g. custom.done (reserved prefixes are rejected by the API)');
    default: return null;
  }
}

function Runs({ s, wf, onClose }: { s: Scope; wf: Workflow; onClose: () => void }) {
  const q = useAsync(() => api<Exec[]>(`${s.base}/workflows/${wf.id}/executions`), [wf.id]);
  const [sel, setSel] = useState<string | null>(null);
  const detail = useAsync(() => (sel ? api<ExecDetail>(`${s.base}/workflows/executions/${sel}`) : Promise.resolve(null)), [sel]);
  return (
    <Card title={`Runs — ${wf.name}`} className="mt-5" action={<span className="flex gap-1"><Button variant="secondary" onClick={() => { void q.reload(); void detail.reload(); }}>Refresh</Button><Button variant="ghost" onClick={onClose}>Close</Button></span>}>
      {q.error ? <ErrorBanner message={q.error} onRetry={() => void q.reload()} /> :
        <Table rows={q.data ?? []} rowKey={(x) => x.id} empty={<p className="text-sm text-slate-500">No runs yet.</p>}
          columns={[{ header: 'Started', render: (x) => <button className="text-brand-600 hover:underline" onClick={() => setSel(x.id)}>{fmtDate(x.createdAt)}</button> }, { header: 'Source', render: (x) => x.triggerSource }, { header: 'Status', render: (x) => <Badge tone={statusTone(x.status)}>{x.status}</Badge> }, { header: 'Attempt', render: (x) => x.attempt }, { header: 'Error', render: (x) => <span className="text-xs text-bad">{x.error ?? ''}</span> }]} />}
      {detail.data && (
        <div className="mt-5 space-y-3"><p className="text-sm font-medium text-slate-200">Run detail</p>
          <Table rows={detail.data.steps} rowKey={(x) => `${x.index}-${x.type}-${x.status}-${x.durationMs}`} columns={[{ header: '#', render: (x) => x.index }, { header: 'Step', render: (x) => x.type }, { header: 'Status', render: (x) => <Badge tone={statusTone(x.status)}>{x.status}</Badge> }, { header: 'ms', render: (x) => x.durationMs }, { header: 'Output', render: (x) => <code className="break-all text-xs text-slate-400">{x.output}</code> }]} />
          <Json value={detail.data.triggerPayload} /></div>
      )}
    </Card>
  );
}
