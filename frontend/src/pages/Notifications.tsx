import { useState, type FormEvent } from 'react';
import { Bell, Mail, MessageSquare } from 'lucide-react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, ErrorBanner, Field } from '../components/ui';
import { Section, Table, TextArea, Tabs, fmtDate, ProjectScope, type Scope } from '../components/kit';
import { ChoiceMenu } from '../components/ChoiceMenu';
import { errMsg, useAsync } from '../components/useAsync';

interface Template { id: string; name: string; channel: string; subject: string | null; body: string; createdAt: string }
interface Delivery { id: string; channel: string; recipient: string; subject: string | null; status: string; attempts: number; lastError: string | null; createdAt: string; sentAt: string | null }

const channels = [
  { value: 'EMAIL', label: 'Email', description: 'Send to an email address', icon: <Mail size={16} /> },
  { value: 'SMS', label: 'SMS', description: 'Send a text message to a phone number', icon: <MessageSquare size={16} /> },
  { value: 'PUSH', label: 'Push', description: 'Send through the configured push webhook', icon: <Bell size={16} /> },
];

function ChannelField({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  return (
    <div>
      <p className="mb-1.5 text-sm font-medium text-slate-200">Channel</p>
      <ChoiceMenu label="Channel" value={value} choices={channels} onChange={onChange} />
    </div>
  );
}

export function NotificationsPage() {
  const [tab, setTab] = useState('deliveries');
  return (
    <ProjectScope title="Notifications" subtitle="Email, SMS and push with templates, retries and delivery tracking.">
      {(s) => (
        <>
          <Tabs tabs={[{ id: 'deliveries', label: 'Deliveries' }, { id: 'templates', label: 'Templates' }, { id: 'send', label: 'Send test' }]} value={tab} onChange={setTab} />
          {tab === 'deliveries' && <Deliveries s={s} />}
          {tab === 'templates' && <Templates s={s} />}
          {tab === 'send' && <Send s={s} />}
        </>
      )}
    </ProjectScope>
  );
}

function Deliveries({ s }: { s: Scope }) {
  const q = useAsync(() => api<Delivery[]>(`/orgs/${s.orgId}/notifications/deliveries`), [s.orgId]);
  return (
    <Section title="Recent deliveries" state={q} action={<Button variant="secondary" onClick={() => void q.reload()}>Refresh</Button>}>
      <p className="mb-3 text-xs text-slate-500">Queued messages are sent by a background dispatcher and retried with exponential backoff (5 attempts). Email uses the configured SMTP server (or the log driver in development); SMS needs Twilio-style credentials; push posts to a configured webhook.</p>
      <Table rows={q.data ?? []} rowKey={(d) => d.id} empty={<p className="text-sm text-slate-500">No notifications sent yet.</p>}
        columns={[{ header: 'Channel', render: (d) => <Badge>{d.channel}</Badge> }, { header: 'To', render: (d) => <span className="text-xs">{d.recipient}</span> }, { header: 'Subject', render: (d) => d.subject ?? '—' },
          { header: 'Status', render: (d) => <Badge tone={d.status === 'SENT' ? 'good' : d.status === 'FAILED' ? 'bad' : 'warn'}>{d.status}</Badge> }, { header: 'Attempts', render: (d) => d.attempts }, { header: 'Created', render: (d) => fmtDate(d.createdAt) }, { header: 'Error', render: (d) => <span className="text-xs text-slate-500">{d.lastError ?? ''}</span> }]} />
    </Section>
  );
}

function Templates({ s }: { s: Scope }) {
  const canWrite = atLeast(s.role, 'DEVELOPER');
  const q = useAsync(() => api<Template[]>(`/orgs/${s.orgId}/notifications/templates`), [s.orgId]);
  const [f, setF] = useState({ name: '', channel: 'EMAIL', subject: '', body: '' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [del, setDel] = useState<Template | null>(null);
  const create = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`/orgs/${s.orgId}/notifications/templates`, { method: 'POST', body: { ...f, subject: f.subject || null } }); setF({ name: '', channel: 'EMAIL', subject: '', body: '' }); await q.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const remove = async () => { if (!del) return; try { await api(`/orgs/${s.orgId}/notifications/templates/${del.id}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="Templates" state={q}>
        <Table rows={q.data ?? []} rowKey={(t) => t.id} empty={<p className="text-sm text-slate-500">No templates. Use <code>{'{{variable}}'}</code> placeholders in subject and body.</p>}
          columns={[{ header: 'Name', render: (t) => t.name }, { header: 'Channel', render: (t) => <Badge>{t.channel}</Badge> }, { header: 'Subject', render: (t) => t.subject ?? '—' }, { header: 'Body', render: (t) => <span className="line-clamp-2 text-xs text-slate-400">{t.body}</span> }, { header: '', className: 'text-right', render: (t) => canWrite && <Button variant="ghost" onClick={() => setDel(t)}>Delete</Button> }]} />
      </Section>
      {canWrite && (
        <Card title="New template">
          <form onSubmit={create} className="space-y-3">
            <div className="grid gap-3 md:grid-cols-2">
              <Field label="Name" className="h-10" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required />
              <ChannelField value={f.channel} onChange={(channel) => setF({ ...f, channel })} />
            </div>
            <Field label="Subject" value={f.subject} onChange={(e) => setF({ ...f, subject: e.target.value })} />
            <TextArea label="Body" rows={5} value={f.body} onChange={(e) => setF({ ...f, body: e.target.value })} required />
            <Button type="submit" loading={busy}>Create template</Button>
          </form>
        </Card>
      )}
      {del && <ConfirmDialog title="Delete template" message={`Delete "${del.name}"?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Send({ s }: { s: Scope }) {
  const tpl = useAsync(() => api<Template[]>(`/orgs/${s.orgId}/notifications/templates`), [s.orgId]);
  const [f, setF] = useState({ channel: 'EMAIL', to: '', template: '', subject: '', body: '', vars: '{}' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [ok, setOk] = useState<string | null>(null);
  const canSend = atLeast(s.role, 'DEVELOPER');
  const send = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null); setOk(null);
    try {
      const r = await api<{ id?: string; deliveryId?: string }>(`${s.base}/notifications/send`, { method: 'POST', body: { channel: f.channel, to: f.to, template: f.template || null, subject: f.subject || null, body: f.body || null, vars: JSON.parse(f.vars || '{}') } });
      setOk(`Queued${r.id ?? r.deliveryId ? ` (${r.id ?? r.deliveryId})` : ''}. Check Deliveries for status.`);
    } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  if (!canSend) return <p className="text-sm text-slate-500">Developer role or above is required.</p>;
  return (
    <Card title="Send a notification">
      <form onSubmit={send} className="max-w-xl space-y-3">
        <div className="grid gap-3 md:grid-cols-2">
          <ChannelField value={f.channel} onChange={(channel) => setF((previous) => channel === previous.channel ? previous : { ...previous, channel, template: '' })} />
          <Field label="To" className="h-10" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} required />
        </div>
        <div>
          <p className="mb-1.5 text-sm font-medium text-slate-200">Template (optional)</p>
          <ChoiceMenu label="Template" value={f.template} onChange={(template) => setF({ ...f, template })} choices={[
            { value: '', label: 'Write a message' },
            ...(tpl.data ?? []).filter((t) => t.channel === f.channel).map((t) => ({ value: t.name, label: t.name })),
          ]} />
        </div>
        {!f.template && <><Field label="Subject" value={f.subject} onChange={(e) => setF({ ...f, subject: e.target.value })} /><TextArea label="Body" rows={4} value={f.body} onChange={(e) => setF({ ...f, body: e.target.value })} required /></>}
        <TextArea label="Variables (JSON)" mono rows={2} value={f.vars} onChange={(e) => setF({ ...f, vars: e.target.value })} />
        {err && <ErrorBanner message={err} />}{ok && <p className="text-sm text-good">{ok}</p>}
        <Button type="submit" loading={busy}>Send</Button>
      </form>
    </Card>
  );
}
