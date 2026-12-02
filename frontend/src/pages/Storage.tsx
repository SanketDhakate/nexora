import { useRef, useState } from 'react';
import { api } from '../api/client';
import { atLeast } from '../api/types';
import { Button, Card, ConfirmDialog, EmptyState, ErrorBanner, Field } from '../components/ui';
import { ProjectScope, SecretModal, Section, Stat, Table, fmtBytes, fmtDate, type Scope } from '../components/kit';
import { errMsg, useAsync } from '../components/useAsync';

interface Obj { key: string; size: number; contentType: string | null; createdAt: string }

export function StoragePage() {
  return <ProjectScope title="Storage" subtitle="Object storage with per-project isolation, quotas, and expiring signed URLs.">{(s) => <Inner s={s} />}</ProjectScope>;
}

function Inner({ s }: { s: Scope }) {
  const [prefix, setPrefix] = useState('');
  const q = useAsync(() => api<Obj[]>(`${s.base}/storage/objects${prefix ? `?prefix=${encodeURIComponent(prefix)}` : ''}`), [s.base, prefix]);
  const file = useRef<HTMLInputElement>(null);
  const [key, setKey] = useState(''); const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const [del, setDel] = useState<Obj | null>(null); const [signed, setSigned] = useState<string | null>(null);
  const canWrite = atLeast(s.role, 'DEVELOPER');
  const used = (q.data ?? []).reduce((a, o) => a + o.size, 0);

  const upload = async () => {
    const f = file.current?.files?.[0]; if (!f) return;
    setBusy(true); setErr(null);
    try {
      const form = new FormData(); form.append('file', f);
      await api(`${s.base}/storage/objects?key=${encodeURIComponent(key || f.name)}`, { method: 'POST', body: form });
      setKey(''); if (file.current) file.current.value = ''; await q.reload();
    } catch (e) { setErr(errMsg(e)); } finally { setBusy(false); }
  };
  const sign = async (o: Obj) => { setErr(null); try { const r = await api<{ url: string }>(`${s.base}/storage/signed-url`, { method: 'POST', body: { key: o.key, expiresInSeconds: 3600 } }); setSigned(location.origin + r.url); } catch (e) { setErr(errMsg(e)); } };
  const download = async (o: Obj) => {
    setErr(null);
    try {
      const r = await api<{ url: string }>(`${s.base}/storage/signed-url`, { method: 'POST', body: { key: o.key, expiresInSeconds: 60 } });
      window.open(r.url, '_blank', 'noopener');
    } catch (e) { setErr(errMsg(e)); }
  };
  const remove = async () => { if (!del) return; try { await api(`${s.base}/storage/object?key=${encodeURIComponent(del.key)}`, { method: 'DELETE' }); setDel(null); await q.reload(); } catch (e) { setErr(errMsg(e)); setDel(null); } };

  return (
    <>
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-3"><Stat label="Objects listed" value={(q.data ?? []).length} /><Stat label="Size listed" value={fmtBytes(used)} /></div>
      {err && <div className="mb-3"><ErrorBanner message={err} /></div>}
      {canWrite && (
        <Card title="Upload" className="mb-5">
          <div className="grid gap-3 md:grid-cols-3 md:items-end">
            <div><label htmlFor="up-file" className="mb-1 block text-xs font-medium text-slate-400">File</label><input id="up-file" ref={file} type="file" className="block w-full text-sm text-slate-300" /></div>
            <Field label="Object key (optional)" value={key} onChange={(e) => setKey(e.target.value)} placeholder="uploads/photo.png" hint="Defaults to the file name" />
            <Button onClick={() => void upload()} loading={busy}>Upload</Button>
          </div>
        </Card>
      )}
      <Section title="Objects" state={q} action={<Field label="Prefix" value={prefix} onChange={(e) => setPrefix(e.target.value)} />}>
        <Table rows={q.data ?? []} rowKey={(o) => o.key} empty={<EmptyState title="No objects" body="Upload a file here or via the data-plane API (POST /data/v1/storage/objects)." />}
          columns={[{ header: 'Key', render: (o) => <code className="break-all text-xs">{o.key}</code> }, { header: 'Size', render: (o) => fmtBytes(o.size) }, { header: 'Type', render: (o) => <span className="text-xs">{o.contentType ?? ''}</span> }, { header: 'Uploaded', render: (o) => fmtDate(o.createdAt) },
            { header: '', className: 'text-right', render: (o) => <span className="flex justify-end gap-1"><Button variant="ghost" onClick={() => void download(o)}>Download</Button><Button variant="ghost" onClick={() => void sign(o)}>Share link</Button>{canWrite && <Button variant="ghost" onClick={() => setDel(o)}>Delete</Button>}</span> }]} />
      </Section>
      {signed && <SecretModal title="Signed URL (valid 1 hour)" secret={signed} note="Anyone with this link can download the object until it expires." onClose={() => setSigned(null)} />}
      {del && <ConfirmDialog title="Delete object" message={`Permanently delete ${del.key}?`} confirmLabel="Delete" onConfirm={() => void remove()} onCancel={() => setDel(null)} />}
    </>
  );
}
