import { useState } from 'react';
import { api } from '../api/client';
import type { ApiKeyCreated } from '../api/types';
import { Button, Card, ErrorBanner, Modal } from '../components/ui';
import { errMsg } from '../components/useAsync';

const testValue = { value: 'Hello from Infralio', ttlSeconds: 60 };

function checkResponse(response: Response, expected: number) {
  if (response.status === expected) return;
  if (response.status === 401) throw new Error('The test key is invalid, expired, or revoked. Create a new test key and try again.');
  if (response.status === 403) throw new Error('The key needs both cache:read and cache:write permissions.');
  if (response.status === 429) throw new Error('The key reached its rate limit. Wait a minute and try again.');
  throw new Error(`The API returned HTTP ${response.status}. Try again in a moment.`);
}

export function FirstApiRequest({ keysPath, onKeyCreated }: { keysPath: string; onKeyCreated: () => void }) {
  const [secret, setSecret] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<string | null>(null);
  const [copyStatus, setCopyStatus] = useState('');
  const url = `${window.location.origin}/data/v1/cache/first-request-example`;
  const example = [
    `curl -i -X PUT '${url}' -H "X-API-Key: $INFRALIO_API_KEY" -H 'Content-Type: application/json' -d '${JSON.stringify(testValue)}'`,
    `curl -i '${url}' -H "X-API-Key: $INFRALIO_API_KEY"`,
  ].join('\n');

  const createKey = async () => {
    setBusy(true);
    setError(null);
    setResult(null);
    setCopyStatus('');
    try {
      const created = await api<ApiKeyCreated>(keysPath, {
        method: 'POST', body: { name: 'First API request', scopes: ['cache:read', 'cache:write'], expiresInDays: 1 },
      });
      setSecret(created.secret);
      onKeyCreated();
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  const run = async () => {
    if (!secret) return;
    setBusy(true);
    setResult(null);
    setError(null);
    try {
      const path = `/data/v1/cache/first-request-${crypto.randomUUID()}`;
      const headers = { 'X-API-Key': secret };
      const signal = AbortSignal.timeout(15000);
      const put = await fetch(path, {
        method: 'PUT', headers: { ...headers, 'Content-Type': 'application/json' }, body: JSON.stringify(testValue), signal,
      });
      checkResponse(put, 204);
      const get = await fetch(path, { headers, signal });
      checkResponse(get, 200);
      const data = await get.json();
      if (data.value !== testValue.value) throw new Error('The API returned an unexpected cache value. Try again.');
      setResult(`HTTP 200 · ${data.value}`);
    } catch (e) {
      setError(e instanceof TypeError || e instanceof DOMException ? 'Could not reach the API. Check your connection and try again.' : errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  const close = () => {
    if (busy) return;
    setSecret(null);
    setError(null);
  };

  const copyExample = async () => {
    try {
      await navigator.clipboard.writeText(example);
      setCopyStatus('Example copied.');
    } catch {
      setCopyStatus('Clipboard unavailable. Select and copy the example.');
    }
  };

  return (
    <>
      <Card title="First API request" className="mt-4" action={<Button onClick={() => void createKey()} loading={busy && !secret} disabled={busy}>Create test key</Button>}>
        <p className="text-sm text-slate-400">Create a cache-only key that expires in one day, then write and read a test value. The value expires after one minute.</p>
        {result && !secret && <p role="status" className="mt-2 text-sm text-good">{result}</p>}
        {error && !secret && <div className="mt-3"><ErrorBanner message={error} /></div>}
      </Card>
      {secret && (
        <Modal title="Test your API key" description="The key is shown once. For the terminal example, set INFRALIO_API_KEY to this value in your shell." onClose={close}>
          <div className="space-y-3">
            <code className="block select-all break-all rounded-xl bg-ink-900 p-3 text-xs text-slate-100">{secret}</code>
            <pre className="overflow-x-auto rounded-xl bg-ink-900 p-3 text-xs text-slate-100">{example}</pre>
            <div className="flex flex-wrap gap-2">
              <Button variant="secondary" onClick={() => void copyExample()}>Copy example</Button>
              <Button onClick={() => void run()} loading={busy}>Run test request</Button>
              <Button variant="ghost" onClick={close} disabled={busy}>Done</Button>
            </div>
            {copyStatus && <p role="status" className="text-sm text-slate-300">{copyStatus}</p>}
            {result && <p role="status" className="text-sm text-good">{result}</p>}
            {error && <ErrorBanner message={error} />}
          </div>
        </Modal>
      )}
    </>
  );
}
