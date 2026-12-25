import { useState, type FormEvent } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Badge, Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field } from '../components/ui';
import { ChoiceField } from '../components/ChoiceMenu';
import { Json, ProjectScope, Section, Stat, Table, Tabs, TextArea, fmtDate, fmtNum, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface Provider { id: string; name: string; kind: string; baseUrl: string; hasKey: boolean; chatModel: string | null; embeddingModel: string | null }
interface Usage { promptTokens: number; completionTokens: number; requests: number; documents: number }
interface Collection { collection: string; chunks: number; updatedAt: string }
interface Rec { severity: string; title: string; detail: string }
const sevTone = (s: string) => (s === 'warning' ? 'warn' : s === 'security' ? 'bad' : s === 'ok' ? 'good' : 'neutral') as 'warn' | 'bad' | 'good' | 'neutral';
const providerKinds = [
  { value: 'OPENAI_COMPATIBLE', label: 'OpenAI-compatible' },
  { value: 'ANTHROPIC', label: 'Anthropic' },
];

export function AiPage() {
  const [tab, setTab] = useState('providers');
  return (
    <ProjectScope title="AI Infrastructure" subtitle="Bring your own model provider: gateway, embeddings, retrieval, token tracking and an MCP server.">
      {(s) => (<><Tabs tabs={[{ id: 'providers', label: 'Providers' }, { id: 'playground', label: 'Playground' }, { id: 'rag', label: 'Knowledge base' }, { id: 'assistant', label: 'Assistant' }, { id: 'mcp', label: 'MCP' }]} value={tab} onChange={setTab} />
        {tab === 'providers' && <Providers s={s} />}{tab === 'playground' && <Playground s={s} />}{tab === 'rag' && <Knowledge s={s} />}{tab === 'assistant' && <Assistant s={s} />}{tab === 'mcp' && <Mcp />}</>)}
    </ProjectScope>
  );
}

function Providers({ s }: { s: Scope }) {
  const q = useAsync(() => api<Provider[]>(`${s.base}/ai/providers`), [s.base]);
  const usage = useAsync(() => api<Usage>(`${s.base}/ai/usage`), [s.base]);
  const [f, setF] = useState({ name: '', kind: 'OPENAI_COMPATIBLE', baseUrl: 'https://api.openai.com/v1', apiKey: '', chatModel: '', embeddingModel: '' });
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null); const [del, setDel] = useState<Provider | null>(null);
  const canWrite = atLeast(s.role, 'ADMIN');
  const kindChange = (kind: string) => setF((previous) => ({ ...previous, kind, baseUrl: kind === 'ANTHROPIC' ? 'https://api.anthropic.com' : 'https://api.openai.com/v1' }));
  const add = async (e: FormEvent) => { e.preventDefault(); setBusy(true); setErr(null); try { await api(`${s.base}/ai/providers`, { method: 'POST', body: { ...f, apiKey: f.apiKey || null, chatModel: f.chatModel || null, embeddingModel: f.embeddingModel || null } }); setF({ ...f, name: '', apiKey: '' }); await q.reload(); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); } };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/ai/providers/${del.id}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {usage.data && <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4"><Stat label="Requests (month)" value={fmtNum(usage.data.requests)} /><Stat label="Prompt tokens" value={fmtNum(usage.data.promptTokens)} /><Stat label="Completion tokens" value={fmtNum(usage.data.completionTokens)} /><Stat label="Stored chunks" value={fmtNum(usage.data.documents)} /></div>}
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="Model providers" state={q}>
        <Table rows={q.data ?? []} rowKey={(p) => p.id} empty={<EmptyState title="No provider yet" body="Add an OpenAI-compatible endpoint (OpenAI, Azure, vLLM, Ollama, …) or Anthropic. Keys are encrypted at rest and never returned." />}
          columns={[{ header: 'Name', render: (p) => p.name }, { header: 'Kind', render: (p) => <Badge>{p.kind}</Badge> }, { header: 'Endpoint', render: (p) => <span className="text-xs">{p.baseUrl}</span> }, { header: 'Chat', render: (p) => p.chatModel ?? '—' }, { header: 'Embeddings', render: (p) => p.embeddingModel ?? '—' }, { header: 'Key', render: (p) => (p.hasKey ? 'stored' : 'none') }, { header: '', className: 'text-right', render: (p) => canWrite && <Button variant="ghost" onClick={() => setDel(p)}>Delete</Button> }]} />
      </Section>
      {canWrite && <Card title="Add provider"><form onSubmit={add} className="space-y-3">
        <div className="grid gap-3 md:grid-cols-3">
          <Field label="Name" className="h-10" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} required />
          <ChoiceField label="Kind" value={f.kind} choices={providerKinds} onChange={kindChange} />
          <Field label="Base URL" className="h-10" value={f.baseUrl} onChange={(e) => setF({ ...f, baseUrl: e.target.value })} required />
        </div>
        <div className="grid gap-3 md:grid-cols-3"><Field label="API key" type="password" value={f.apiKey} onChange={(e) => setF({ ...f, apiKey: e.target.value })} autoComplete="off" /><Field label="Default chat model" value={f.chatModel} onChange={(e) => setF({ ...f, chatModel: e.target.value })} /><Field label="Embedding model" value={f.embeddingModel} onChange={(e) => setF({ ...f, embeddingModel: e.target.value })} hint="Anthropic has no embeddings API" /></div>
        <Button type="submit" loading={busy}>Add provider</Button></form></Card>}
      {del && <ConfirmDialog title="Delete provider" message={`Delete "${del.name}"? Apps calling the gateway will get NO_PROVIDER until another is added.`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Playground({ s }: { s: Scope }) {
  const [prompt, setPrompt] = useState(''); const [system, setSystem] = useState('');
  const [res, setRes] = useState<{ content: string; model: string; usage: { promptTokens: number; completionTokens: number } } | null>(null);
  const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const run = async (e: FormEvent) => {
    e.preventDefault(); setBusy(true); setErr(null); setRes(null);
    const messages = [...(system ? [{ role: 'system', content: system }] : []), { role: 'user', content: prompt }];
    try { setRes(await api(`${s.base}/ai/chat`, { method: 'POST', body: { messages } })); } catch (x) { setErr(errMsg(x)); } finally { setBusy(false); }
  };
  if (!atLeast(s.role, 'DEVELOPER')) return <p className="text-sm text-slate-500">Developer role or above is required.</p>;
  return (
    <Card title="Gateway playground">
      <form onSubmit={run} className="max-w-2xl space-y-3"><TextArea label="System prompt (optional)" rows={2} value={system} onChange={(e) => setSystem(e.target.value)} /><TextArea label="Message" rows={4} value={prompt} onChange={(e) => setPrompt(e.target.value)} required /><Button type="submit" loading={busy}>Send</Button></form>
      {err && <div className="mt-3"><ErrorBanner message={err} /></div>}
      {res && <div className="mt-4 space-y-2"><p className="whitespace-pre-wrap rounded-xl border border-ink-700 bg-ink-900 p-3 text-sm text-slate-200">{res.content}</p><p className="text-xs text-slate-500">{res.model} · {res.usage.promptTokens} prompt + {res.usage.completionTokens} completion tokens (counted against usage)</p></div>}
    </Card>
  );
}

function Knowledge({ s }: { s: Scope }) {
  const cols = useAsync(() => api<Collection[]>(`${s.base}/ai/collections`), [s.base]);
  const [del, setDel] = useState<Collection | null>(null); const [err, setErr] = useState<string | null>(null);
  const remove = async () => { if (!del) return; try { await api(`${s.base}/ai/collections/${encodeURIComponent(del.collection)}`, { method: 'DELETE' }); setDel(null); await cols.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };
  return (
    <>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      <Section title="Collections" state={cols}>
        <p className="mb-3 text-xs text-slate-500">Ingest text with <code>POST /data/v1/ai/documents</code> (chunked + embedded) and search with <code>POST /data/v1/ai/documents/query</code> — add <code>"answer": true</code> for a grounded answer with citations. Queries scan up to 5,000 chunks per collection; for larger corpora, move the column to pgvector (see docs).</p>
        <Table rows={cols.data ?? []} rowKey={(c) => c.collection} empty={<p className="text-sm text-slate-500">No documents ingested.</p>} columns={[{ header: 'Collection', render: (c) => c.collection }, { header: 'Chunks', render: (c) => c.chunks }, { header: 'Updated', render: (c) => fmtDate(c.updatedAt) }, { header: '', className: 'text-right', render: (c) => atLeast(s.role, 'DEVELOPER') && <Button variant="ghost" onClick={() => setDel(c)}>Delete</Button> }]} />
      </Section>
      {del && <ConfirmDialog title="Delete collection" message={`Delete all ${del.chunks} chunks in "${del.collection}"?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}

function Assistant({ s }: { s: Scope }) {
  const q = useAsync(() => api<Rec[]>(`${s.base}/ai/recommendations`), [s.base]);
  return (
    <Section title="Recommendations" state={q} action={<Button variant="secondary" onClick={() => void q.reload()}>Refresh</Button>}>
      <p className="mb-3 text-xs text-slate-500">Rule-based checks over your last 24 hours of gateway traffic, router statistics and key hygiene. No model is called and no data leaves the platform.</p>
      <ul className="space-y-2">{(q.data ?? []).map((r) => <li key={r.title} className="rounded-xl border border-ink-700 p-3"><p className="flex items-center gap-2 text-sm font-medium text-slate-100"><Badge tone={sevTone(r.severity)}>{r.severity}</Badge>{r.title}</p><p className="mt-1 text-sm text-slate-400">{r.detail}</p></li>)}</ul>
    </Section>
  );
}

function Mcp() {
  const example = { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'query_database', arguments: { target: 'orders', filter: { status: 'open' }, limit: 20 } } };
  return (
    <Card title="Model Context Protocol server">
      <p className="mb-3 text-sm text-slate-300">POST JSON-RPC 2.0 to <code>/mcp</code> with a project API key. Tools: <code>query_database</code> (scope <code>database:read</code>), <code>search_documents</code> (<code>ai:invoke</code>), <code>send_notification</code> (<code>notifications:send</code>). Use an MCP client that supports HTTP transport and a custom Authorization header.</p>
      <Json value={example} />
    </Card>
  );
}
