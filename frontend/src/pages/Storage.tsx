import { useRef, useState, type FormEvent } from 'react';
import { Upload } from 'lucide-react';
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
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [key, setKey] = useState(''); const [busy, setBusy] = useState(false); const [err, setErr] = useState<string | null>(null);
  const [del, setDel] = useState<Obj | null>(null); const [signed, setSigned] = useState<string | null>(null);
  const canWrite = atLeast(s.role, 'DEVELOPER');
  const used = (q.data ?? []).reduce((a, o) => a + o.size, 0);

  const upload = async (event: FormEvent) => {
    event.preventDefault();
    if (!selectedFile || busy) return;
    setBusy(true); setErr(null);
    try {
      const form = new FormData(); form.append('file', selectedFile);
      await api(`${s.base}/storage/objects?key=${encodeURIComponent(key || selectedFile.name)}`, { method: 'POST', body: form });
      setKey(''); setSelectedFile(null); if (file.current) file.current.value = ''; await q.reload();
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
          <form onSubmit={upload} className="grid items-start gap-4 sm:grid-cols-2 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_auto]">
            <div className="min-w-0">
              <label htmlFor="up-file" className="mb-1.5 block text-sm font-medium text-slate-200">File</label>
              <input id="up-file" ref={file} type="file" disabled={busy}
                onChange={(event) => setSelectedFile(event.target.files?.[0] ?? null)}
                className="block h-10 w-full cursor-pointer truncate rounded-lg border border-ink-700 bg-ink-900 text-sm text-slate-200 file:mr-3 file:h-full file:cursor-pointer file:border-0 file:bg-ink-800 file:px-3 file:text-sm file:font-medium file:text-slate-100 hover:file:bg-brand-100 disabled:opacity-60" />
            </div>
            <Field label="Object key (optional)" className="h-10" disabled={busy} value={key} onChange={(e) => setKey(e.target.value)} placeholder="uploads/photo.png" hint="Defaults to the file name" />
            <Button type="submit" disabled={!selectedFile} loading={busy} className="h-10 sm:col-span-2 sm:justify-self-start lg:col-span-1 lg:mt-[1.625rem]">
              {!busy && <Upload size={16} aria-hidden="true" />} Upload
            </Button>
          </form>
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
