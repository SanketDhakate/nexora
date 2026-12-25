import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { Infralio, InfralioError } from '../src/index.js';

/** Starts a mock INFRALIO data plane; `handler(req, body)` returns [status, json|Buffer, headers?]. */
async function server(handler) {
  const seen = [];
  const srv = http.createServer(async (req, res) => {
    const chunks = []; for await (const c of req) chunks.push(c);
    const raw = Buffer.concat(chunks);
    const entry = { method: req.method, url: req.url, headers: req.headers, raw, body: req.headers['content-type']?.includes('json') && raw.length ? JSON.parse(raw) : undefined };
    seen.push(entry);
    const [status, payload, headers = {}] = handler(entry, seen.length);
    res.writeHead(status, { ...(Buffer.isBuffer(payload) ? {} : { 'Content-Type': 'application/json' }), ...headers });
    res.end(payload === undefined ? undefined : Buffer.isBuffer(payload) ? payload : JSON.stringify(payload));
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  return { seen, baseUrl: `http://127.0.0.1:${srv.address().port}`, close: () => srv.close() };
}

test('requires an api key', () => assert.throws(() => new Infralio({}), TypeError));

test('sends bearer auth and the db request body', async () => {
  const s = await server(() => [200, { data: [{ id: 1 }], rule: 'r', cached: false }]);
  const n = new Infralio({ apiKey: 'nxk_test', baseUrl: s.baseUrl });
  const r = await n.db.select('users', { filter: { active: true }, limit: 5 });
  assert.deepEqual(r.data, [{ id: 1 }]);
  assert.equal(s.seen[0].headers.authorization, 'Bearer nxk_test');
  assert.equal(s.seen[0].url, '/data/v1/db/query');
  assert.deepEqual(s.seen[0].body, { target: 'users', operation: 'SELECT', filter: { active: true }, limit: 5 });
  s.close();
});

test('cache.get returns null on 404 and url-encodes keys', async () => {
  const s = await server((req) => (req.url.endsWith('missing') ? [404, { code: 'NOT_FOUND', detail: 'Key not found' }] : [200, { key: 'a b', value: 'v' }]));
  const n = new Infralio({ apiKey: 'k', baseUrl: s.baseUrl });
  assert.equal(await n.cache.get('missing'), null);
  assert.equal(await n.cache.get('a b'), 'v');
  assert.equal(s.seen[1].url, '/data/v1/cache/a%20b');
  s.close();
});

test('errors carry status, code and field errors', async () => {
  const s = await server(() => [403, { code: 'INSUFFICIENT_SCOPE', detail: 'API key lacks required scope: cache:write' }]);
  const n = new Infralio({ apiKey: 'k', baseUrl: s.baseUrl, retries: 0 });
  await assert.rejects(() => n.cache.set('k', 'v'), (e) => e instanceof InfralioError && e.status === 403 && e.code === 'INSUFFICIENT_SCOPE' && /cache:write/.test(e.message));
  s.close();
});

test('retries idempotent requests on 503 but never retries POST', async () => {
  const s = await server((_r, n) => (n < 3 ? [503, { code: 'UNAVAILABLE', detail: 'busy' }] : [200, { key: 'k', value: 'ok' }]));
  const n = new Infralio({ apiKey: 'k', baseUrl: s.baseUrl, retries: 3 });
  assert.equal(await n.cache.get('k'), 'ok');
  assert.equal(s.seen.length, 3);
  s.close();
  const s2 = await server(() => [503, { code: 'UNAVAILABLE', detail: 'busy' }]);
  const n2 = new Infralio({ apiKey: 'k', baseUrl: s2.baseUrl, retries: 3 });
  await assert.rejects(() => n2.db.insert('t', { a: 1 }), InfralioError);
  assert.equal(s2.seen.length, 1);
  s2.close();
});

test('storage upload sends multipart with the key as a query parameter', async () => {
  const s = await server(() => [201, { key: 'docs/a.txt', size: 5 }]);
  const n = new Infralio({ apiKey: 'k', baseUrl: s.baseUrl });
  await n.storage.upload('docs/a.txt', 'hello', { contentType: 'text/plain' });
  assert.equal(s.seen[0].url, '/data/v1/storage/objects?key=docs%2Fa.txt');
  assert.match(s.seen[0].headers['content-type'], /^multipart\/form-data/);
  assert.match(s.seen[0].raw.toString(), /filename="a\.txt"[\s\S]*hello/);
  s.close();
});

test('storage download returns raw bytes', async () => {
  const s = await server(() => [200, Buffer.from([1, 2, 3, 255])]);
  const n = new Infralio({ apiKey: 'k', baseUrl: s.baseUrl });
  assert.deepEqual([...(await n.storage.download('x'))], [1, 2, 3, 255]);
  s.close();
});

test('auth, events, workflows, secrets, ai and errors hit the documented routes', async () => {
  const s = await server(() => [200, {}]);
  const n = new Infralio({ apiKey: 'k', baseUrl: s.baseUrl });
  await n.auth.signIn('a@b.co', 'pw');
  await n.events.publish('order.created', { id: 1 });
  await n.workflows.run('wf-1', { x: 1 });
  await n.secrets.get('STRIPE_KEY');
  await n.ai.search('hello', { topK: 3, answer: true });
  await n.errors.report(new Error('boom'), { user: 1 });
  assert.deepEqual(s.seen.map((r) => `${r.method} ${r.url}`), [
    'POST /data/v1/auth/signin', 'POST /data/v1/events', 'POST /data/v1/workflows/wf-1/run', 'GET /data/v1/secrets/STRIPE_KEY',
    'POST /data/v1/ai/documents/query', 'POST /data/v1/errors']);
  assert.equal(s.seen[5].body.message, 'boom');
  assert.ok(s.seen[5].body.stack.includes('boom'));
  s.close();
});

test('network failures surface as InfralioError and requests time out', async () => {
  const n = new Infralio({ apiKey: 'k', baseUrl: 'http://127.0.0.1:1', retries: 0 });
  await assert.rejects(() => n.cache.get('x'), (e) => e instanceof InfralioError && e.code === 'NETWORK_ERROR');
  const srv = http.createServer(() => { /* never responds */ });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const slow = new Infralio({ apiKey: 'k', baseUrl: `http://127.0.0.1:${srv.address().port}`, timeoutMs: 100, retries: 0 });
  await assert.rejects(() => slow.cache.get('x'), (e) => e.code === 'NETWORK_ERROR' && /timed out/.test(e.message));
  srv.closeAllConnections?.(); srv.close();
});

test('realtime url swaps scheme and carries the key', () => {
  const n = new Infralio({ apiKey: 'nxk_x', baseUrl: 'https://api.example.com/' });
  assert.equal(n.realtime.url(), 'wss://api.example.com/ws?apiKey=nxk_x');
});
