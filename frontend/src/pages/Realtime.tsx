import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { api, refreshSession, session } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ErrorBanner, Field } from '../components/ui';
import { ProjectScope, Table, TextArea, type Scope } from '../components/kit';
import { useAsync } from '../components/useAsync';

interface Msg { at: string; type: string; channel?: string; data?: unknown; raw?: string }

export function RealtimePage() {
  return <ProjectScope title="Real-Time" subtitle="WebSocket channels with presence. Platform events (deployments, alerts, errors) are pushed to the “events” channel.">{(s) => <Inner s={s} />}</ProjectScope>;
}

function Inner({ s }: { s: Scope }) {
  const [state, setState] = useState<'closed' | 'connecting' | 'open'>('closed');
  const [log, setLog] = useState<Msg[]>([]);
  const [channel, setChannel] = useState('events');
  const [payload, setPayload] = useState('{"hello":"world"}');
  const [err, setErr] = useState<string | null>(null);
  const ws = useRef<WebSocket | null>(null);
  const canPublish = atLeast(s.role, 'DEVELOPER');

  const push = useCallback((m: Omit<Msg, 'at'>) => setLog((l) => [{ at: new Date().toLocaleTimeString(), ...m }, ...l].slice(0, 200)), []);

  const connect = useCallback(async () => {
    setErr(null); setState('connecting');
    if (!session.hasAccessToken()) await refreshSession();
    const token = session.getAccessToken();
    if (!token) { setErr('Not signed in'); setState('closed'); return; }
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    const sock = new WebSocket(`${proto}://${location.host}/ws?token=${encodeURIComponent(token)}&orgId=${s.orgId}&projectId=${s.projectId}`);
    ws.current = sock;
    sock.onopen = () => { setState('open'); sock.send(JSON.stringify({ type: 'subscribe', channel: 'events' })); };
    sock.onmessage = (ev) => { try { const m = JSON.parse(ev.data as string); push({ type: m.type, channel: m.channel, data: m.data ?? m.message ?? m.action }); } catch { push({ type: 'raw', raw: String(ev.data) }); } };
    sock.onerror = () => setErr('WebSocket error — check the connection and your role.');
    sock.onclose = () => { setState('closed'); ws.current = null; };
  }, [s.orgId, s.projectId, push]);

  useEffect(() => () => ws.current?.close(), []);

  const send = (obj: object) => { if (ws.current?.readyState === WebSocket.OPEN) ws.current.send(JSON.stringify(obj)); };
  const subscribe = (e: FormEvent) => { e.preventDefault(); send({ type: 'subscribe', channel }); };
  const publish = () => { try { send({ type: 'publish', channel, data: JSON.parse(payload) }); } catch { setErr('Payload must be valid JSON'); } };
  const presence = useAsync(() => api<{ clientId: string; label: string }[]>(`${s.base}/realtime/presence?channel=${encodeURIComponent(channel)}`), [s.base, channel]);

  return (
    <>
      {err && <div className="mb-4"><ErrorBanner message={err} /></div>}
      <Card title="Live console" className="mb-5" action={state === 'open' ? <Button variant="secondary" onClick={() => ws.current?.close()}>Disconnect</Button> : <Button onClick={() => void connect()} loading={state === 'connecting'}>Connect</Button>}>
        <div className="mb-3 flex items-center gap-2 text-sm text-slate-400"><Badge tone={state === 'open' ? 'good' : 'neutral'}>{state}</Badge> Connected as your console session to this project.</div>
        <form onSubmit={subscribe} className="grid gap-3 md:grid-cols-3 md:items-end">
          <Field label="Channel" value={channel} onChange={(e) => setChannel(e.target.value)} pattern="[A-Za-z0-9:_.\-]{1,100}" />
          <Button type="submit" variant="secondary" disabled={state !== 'open'}>Subscribe</Button>
        </form>
        {canPublish && <div className="mt-4 space-y-3"><TextArea label="Publish JSON payload" mono rows={3} value={payload} onChange={(e) => setPayload(e.target.value)} /><Button onClick={publish} disabled={state !== 'open'}>Publish</Button></div>}
      </Card>
      <div className="grid gap-5 md:grid-cols-3">
        <Card title="Messages" className="md:col-span-2">
          {log.length === 0 ? <p className="text-sm text-slate-500">Nothing yet. Connect, then publish or trigger a platform event.</p> :
            <ul className="max-h-96 space-y-1 overflow-auto font-mono text-xs">{log.map((m, i) => <li key={i} className="border-b border-ink-700 py-1 text-slate-300"><span className="text-slate-500">{m.at}</span> <Badge>{m.type}</Badge> {m.channel && <span className="text-brand-600">#{m.channel}</span>} {m.data !== undefined && <span>{typeof m.data === 'string' ? m.data : JSON.stringify(m.data)}</span>}{m.raw}</li>)}</ul>}
        </Card>
        <Card title={`Presence — #${channel}`} action={<Button variant="ghost" onClick={() => void presence.reload()}>Refresh</Button>}>
          <Table rows={presence.data ?? []} rowKey={(p) => p.clientId} empty={<p className="text-sm text-slate-500">No clients subscribed.</p>} columns={[{ header: 'Client', render: (p) => <span className="text-xs">{p.label}</span> }]} />
          <p className="mt-3 text-xs text-slate-500">Apps connect with <code>/ws?apiKey=…</code> and an API key scoped <code>realtime:subscribe</code> / <code>realtime:publish</code>.</p>
        </Card>
      </div>
    </>
  );
}
