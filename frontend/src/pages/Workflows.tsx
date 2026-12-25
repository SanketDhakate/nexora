import { useState, type FormEvent } from 'react';
import { ArrowDown, ArrowUp, Clock3, Play, Plus, Radio, Trash2, Webhook, Workflow as WorkflowIcon } from 'lucide-react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field, IconTile, Modal } from '../components/ui';
import { Json, ProjectScope, SecretModal, Section, Table, TextArea, fmtDate, type Scope } from '../components/kit';
import { ChoiceField } from '../components/ChoiceMenu';
import { errMsg, useAsync } from '../components/useAsync';

type StepType = 'log' | 'delay' | 'http' | 'notify' | 'db' | 'event';
interface Step { type: StepType; [k: string]: unknown }
interface Workflow { id: string; name: string; definition: { steps: Step[] }; triggerType: string; cron: string | null; eventName: string | null; retryMax: number; retryBackoffSeconds: number; enabled: boolean; nextRunAt: string | null; hasWebhookToken: boolean }
interface Exec { id: string; status: string; attempt: number; triggerSource: string; error: string | null; createdAt: string; startedAt: string | null; finishedAt: string | null }
interface ExecDetail extends Exec { triggerPayload: unknown; steps: { index: number; type: string; status: string; output: string | null; durationMs: number }[] }

const DEFAULTS: Record<StepType, Step> = {
  log: { type: 'log', message: 'Hello {{trigger.name}}' }, delay: { type: 'delay', seconds: 1 },
  http: { type: 'http', method: 'POST', url: 'https://example.com/hook', body: '{"id":"{{trigger.id}}"}' },
  notify: { type: 'notify', channel: 'EMAIL', to: '{{trigger.email}}', subject: 'Hi', body: 'Hello from Infralio' },
  db: { type: 'db', target: 'users', operation: 'SELECT', limit: 10 }, event: { type: 'event', name: 'workflow.done'.replace('workflow.', 'custom.'), payload: {} },
};
const statusTone = (s: string) => (s === 'SUCCEEDED' ? 'good' : s === 'FAILED' ? 'bad' : 'warn') as 'good' | 'bad' | 'warn';
const triggerLabels: Record<string, string> = { MANUAL: 'Manual', SCHEDULE: 'Scheduled', WEBHOOK: 'Webhook', EVENT: 'Event' };
const triggers = [
  { value: 'MANUAL', label: 'Manual', description: 'Start a run from the console or API', icon: <Play size={16} /> },
  { value: 'SCHEDULE', label: 'Scheduled', description: 'Run on a recurring UTC schedule', icon: <Clock3 size={16} /> },
  { value: 'WEBHOOK', label: 'Webhook', description: 'Start a run when a webhook receives a request', icon: <Webhook size={16} /> },
  { value: 'EVENT', label: 'Event', description: 'Run when the project receives a named event', icon: <Radio size={16} /> },
];
const stepLabels: Record<StepType, string> = { log: 'Log message', delay: 'Wait', http: 'HTTP request', notify: 'Send notification', db: 'Database operation', event: 'Publish event' };
const choices = (values: string[]) => values.map((value) => ({ value, label: value }));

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
      <Section title="Workflows" state={q} action={canWrite && <Button onClick={() => setEdit('new')}><Plus size={16} aria-hidden="true" />New workflow</Button>}>
        {(q.data ?? []).length === 0 ? <EmptyState title="No workflows yet" body="Create a workflow to chain HTTP calls, notifications, database operations, or custom events." icon={<WorkflowIcon size={19} aria-hidden="true" />} /> : (
          <ul aria-label="Workflows" className="space-y-2.5">
            {q.data?.map((workflow) => (
              <li key={workflow.id} className="module-panel grid min-w-0 gap-x-5 gap-y-3 rounded-xl border border-ink-700 p-3.5 sm:grid-cols-2 xl:grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)_minmax(0,0.95fr)_auto] xl:items-center">
                <div className="flex min-w-0 items-center gap-3">
                  <IconTile className="border-transparent bg-brand-100 text-brand-500"><WorkflowIcon size={18} aria-hidden="true" /></IconTile>
                  <div className="min-w-0">
                    <button type="button" className="block max-w-full break-words text-left font-semibold text-slate-100 hover:text-brand-500 hover:underline" onClick={() => setView(workflow)}>{workflow.name}</button>
                    <p className="mt-1 text-xs text-slate-200">{workflow.definition.steps.length} {workflow.definition.steps.length === 1 ? 'step' : 'steps'} · {workflow.retryMax} {workflow.retryMax === 1 ? 'retry' : 'retries'}</p>
                  </div>
                </div>
                <div className="min-w-0">
                  <span className="inline-flex items-center gap-1.5 text-sm font-medium text-slate-100">
                    <span className="text-brand-500 empty:hidden" aria-hidden="true">{triggers.find((trigger) => trigger.value === workflow.triggerType)?.icon}</span>
                    {triggerLabels[workflow.triggerType] ?? workflow.triggerType}
                  </span>
                  {(workflow.cron || workflow.eventName) && <div className="mt-1">
                    <code className="inline-block max-w-full break-all rounded border border-ink-700 bg-ink-950/65 px-1.5 py-0.5 text-xs text-slate-200">{workflow.cron || workflow.eventName}</code>
                  </div>}
                </div>
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
                  <Badge tone={workflow.enabled ? 'good' : 'neutral'}>{workflow.enabled ? 'Enabled' : 'Disabled'}</Badge>
                  {workflow.nextRunAt && <time dateTime={workflow.nextRunAt} className="num inline-flex items-center gap-1.5 text-xs text-slate-200"><Clock3 size={14} className="shrink-0" aria-hidden="true" /><span>Next run {fmtDate(workflow.nextRunAt)}</span></time>}
                </div>
                {canWrite && <div className="flex flex-wrap items-center gap-1 sm:justify-end">
                  <Button variant="secondary" onClick={() => void run(workflow)} disabled={!workflow.enabled}><Play size={14} aria-hidden="true" />Run</Button>
                  {workflow.triggerType === 'WEBHOOK' && <Button variant="ghost" onClick={() => void rotate(workflow)}>New URL</Button>}
                  <Button variant="ghost" onClick={() => setEdit(workflow)}>Edit</Button>
                  <Button variant="ghost" aria-label={`Delete ${workflow.name}`} title="Delete workflow" className="px-2.5 hover:text-bad" onClick={() => setDel(workflow)}><Trash2 size={16} aria-hidden="true" /></Button>
                </div>}
              </li>
            ))}
          </ul>
        )}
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
    <Modal title={wf ? 'Edit workflow' : 'New workflow'} description="Choose what starts the workflow and define its steps in the order they should run." className="console-dialog-indigo-edge max-w-2xl" onClose={onClose}>
      <form onSubmit={submit} className="space-y-5">
        <fieldset className="min-w-0 rounded-xl border border-ink-700 bg-ink-950/35 px-4 pb-4 pt-2">
          <legend className="px-1.5 text-sm font-semibold text-slate-100">Run settings</legend>
          <div className="grid items-start gap-4 sm:grid-cols-2">
            <Field label="Name" className="h-10" value={name} onChange={(e) => setName(e.target.value)} required />
            <ChoiceField label="Trigger" value={trigger} onChange={setTrigger} choices={triggers} />
            {trigger === 'SCHEDULE' && <div className="sm:col-span-2"><Field label="Cron schedule" className="h-10 font-mono" value={cron} onChange={(e) => setCron(e.target.value)} hint="Seconds, minutes, hours, day, month, weekday. Uses UTC and runs at most once per minute." /></div>}
            {trigger === 'EVENT' && <div className="sm:col-span-2"><Field label="Event name" value={eventName} onChange={(e) => setEventName(e.target.value)} placeholder="order.created" /></div>}
            <Field label="Retries" className="h-10" type="number" min={0} max={10} value={retryMax} onChange={(e) => setRetryMax(e.target.value)} />
            <Field label="Retry delay (seconds)" className="h-10" type="number" min={1} value={backoff} onChange={(e) => setBackoff(e.target.value)} />
            <label className="flex w-fit cursor-pointer items-center gap-2.5 text-sm font-medium text-slate-100"><input type="checkbox" className="scope-check size-4" checked={enabled} onChange={(e) => setEnabled(e.target.checked)} /> Enabled</label>
          </div>
        </fieldset>
        <div className="flex flex-wrap items-center justify-between gap-2"><h3 className="text-sm font-semibold text-slate-100">Steps</h3><Button type="button" variant="secondary" onClick={toggleRaw}>{raw ? 'Visual editor' : 'Edit as JSON'}</Button></div>
        {raw ? <TextArea label="Definition" mono rows={14} value={rawText} onChange={(e) => setRawText(e.target.value)} /> : (
          <>
            {steps.map((st, i) => (
              <div key={i} className="rounded-xl border border-ink-700 bg-ink-950/35 p-3.5">
                <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
                  <span className="flex items-center gap-2 text-sm font-semibold text-slate-100"><Badge>{i + 1}</Badge>{stepLabels[st.type] ?? st.type}</span>
                  <span className="flex gap-1">
                    <Button type="button" variant="ghost" className="px-2" disabled={i === 0} onClick={() => move(i, -1)} aria-label={`Move step ${i + 1} up`}><ArrowUp size={15} aria-hidden="true" /></Button>
                    <Button type="button" variant="ghost" className="px-2" disabled={i === steps.length - 1} onClick={() => move(i, 1)} aria-label={`Move step ${i + 1} down`}><ArrowDown size={15} aria-hidden="true" /></Button>
                    <Button type="button" variant="ghost" className="px-2 hover:text-bad" aria-label={`Remove step ${i + 1}`} onClick={() => setSteps(steps.filter((_, j) => j !== i))}><Trash2 size={15} aria-hidden="true" /></Button>
                  </span>
                </div>
                <StepFields step={st} onChange={(k, v) => patch(i, k, v)} />
              </div>
            ))}
            <div className="flex flex-wrap gap-2" aria-label="Add workflow step">{(Object.keys(DEFAULTS) as StepType[]).map((t) => <Button key={t} type="button" variant="secondary" onClick={() => setSteps([...steps, { ...DEFAULTS[t] }])}><Plus size={14} aria-hidden="true" />{stepLabels[t]}</Button>)}</div>
          </>
        )}
        {err && <ErrorBanner message={err} />}
        <div className="flex justify-end gap-2 border-t border-ink-700 pt-4"><Button type="button" variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" loading={busy}>Save</Button></div>
      </form>
    </Modal>
  );
}

function StepFields({ step, onChange }: { step: Step; onChange: (k: string, v: unknown) => void }) {
  const t = (k: string, label: string, hint?: string) => <Field label={label} hint={hint} value={String(step[k] ?? '')} onChange={(e) => onChange(k, e.target.value)} />;
  switch (step.type) {
    case 'log': return t('message', 'Message');
    case 'delay': return <Field label="Seconds (0–60)" type="number" min={0} max={60} value={String(step.seconds ?? 0)} onChange={(e) => onChange('seconds', Number(e.target.value))} />;
    case 'http': return <div className="space-y-3"><div className="grid gap-3 sm:grid-cols-[minmax(0,1fr)_minmax(0,3fr)]"><ChoiceField label="Method" value={String(step.method ?? 'GET')} onChange={(value) => onChange('method', value)} choices={choices(['GET', 'POST', 'PUT', 'PATCH', 'DELETE'])} />{t('url', 'URL', 'Private and loopback addresses are blocked')}</div><TextArea label="Body" mono rows={2} value={String(step.body ?? '')} onChange={(e) => onChange('body', e.target.value)} /></div>;
    case 'notify': return <div className="space-y-3"><div className="grid gap-3 sm:grid-cols-[minmax(0,1fr)_minmax(0,2fr)]"><ChoiceField label="Channel" value={String(step.channel ?? 'EMAIL')} onChange={(value) => onChange('channel', value)} choices={choices(['EMAIL', 'SMS', 'PUSH'])} />{t('to', 'To')}</div>{t('subject', 'Subject')}<TextArea label="Body" rows={2} value={String(step.body ?? '')} onChange={(e) => onChange('body', e.target.value)} /></div>;
    case 'db': return <div className="grid gap-3 sm:grid-cols-3">{t('target', 'Target')}<ChoiceField label="Operation" value={String(step.operation ?? 'SELECT')} onChange={(value) => onChange('operation', value)} choices={choices(['SELECT', 'INSERT', 'UPDATE', 'DELETE'])} /><Field label="Limit" type="number" value={String(step.limit ?? 10)} onChange={(e) => onChange('limit', Number(e.target.value))} /></div>;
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
