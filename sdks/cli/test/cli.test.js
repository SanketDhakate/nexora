import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { run, parseArgs } from '../src/cli.js';

async function mock(handler) {
  const seen = [];
  const srv = http.createServer(async (req, res) => {
    const chunks = []; for await (const c of req) chunks.push(c);
    const raw = Buffer.concat(chunks);
    const e = { method: req.method, url: req.url, headers: req.headers, body: raw.length && req.headers['content-type']?.includes('json') ? JSON.parse(raw) : undefined };
    seen.push(e);
    const [status, payload] = handler(e, seen);
    res.writeHead(status, { 'Content-Type': 'application/json' });
    res.end(payload === undefined ? '' : JSON.stringify(payload));
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  return { seen, url: `http://127.0.0.1:${srv.address().port}`, close: () => { srv.closeAllConnections(); srv.close(); } };
}

function env() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'nxcli-'));
  process.env.INFRALIO_CONFIG_DIR = dir;
  delete process.env.INFRALIO_API_KEY;
  const out = []; const err = [];
  return { dir, out, err, io: { out: (s) => out.push(s), err: (s) => err.push(s) } };
}

test('parseArgs handles flags, inline values and positionals', () => {
  const { flags, pos } = parseArgs(['cache', 'set', 'k', 'v', '--ttl', '60', '--json', '--url=http://x']);
  assert.deepEqual(pos, ['cache', 'set', 'k', 'v']);
  assert.deepEqual(flags, { ttl: '60', json: true, url: 'http://x' });
});

test('login stores tokens with mode 0600; whoami, projects and keys create work', async () => {
  const m = await mock((r) => {
    if (r.url === '/api/v1/auth/login') return [200, { accessToken: 'AT', refreshToken: 'RT', expiresInSeconds: 900, user: { email: 'a@b.co' } }];
    if (r.headers.authorization !== 'Bearer AT') return [401, { code: 'UNAUTHORIZED', detail: 'no' }];
    if (r.url === '/api/v1/me') return [200, { email: 'a@b.co' }];
    if (r.url === '/api/v1/orgs/o1/projects') return [200, [{ id: 'p1', name: 'Demo', slug: 'demo' }]];
    if (r.url === '/api/v1/orgs/o1/projects/p1/api-keys' && r.method === 'POST') return [201, { key: { id: 'k1' }, secret: 'nxk_secret' }];
    return [404, { code: 'NOT_FOUND', detail: r.url }];
  });
  const e = env();
  process.env.INFRALIO_PASSWORD = 'pw';
  try {
    assert.equal(await run(['login', '--url', m.url, '--email', 'a@b.co'], e.io), 0);
    const cfgFile = path.join(e.dir, 'config.json');
    // NTFS has no POSIX permission bits; chmod 0600 reads back as 0666 there, so only enforce the check on POSIX.
    if (os.platform() !== 'win32') assert.equal(fs.statSync(cfgFile).mode & 0o777, 0o600);
    assert.equal(JSON.parse(fs.readFileSync(cfgFile)).profiles.default.accessToken, 'AT');
    assert.equal(await run(['whoami'], e.io), 0);
    assert.equal(await run(['use', 'o1', 'p1'], e.io), 0);
    assert.equal(await run(['projects'], e.io), 0);
    assert.match(e.out.join('\n'), /Demo/);
    assert.equal(await run(['keys', 'create', 'ci', '--scopes', 'cache:read,cache:write', '--expires-days', '30'], e.io), 0);
    const post = m.seen.find((r) => r.method === 'POST' && r.url.endsWith('/api-keys'));
    assert.deepEqual(post.body, { name: 'ci', scopes: ['cache:read', 'cache:write'], expiresInDays: 30 });
    assert.match(e.out.join('\n'), /nxk_secret/);
  } finally {
    delete process.env.INFRALIO_PASSWORD;
    m.close();
  }
});

test('expired access token triggers one refresh and a retry; refreshed tokens are persisted', async () => {
  let fresh = false;
  const m = await mock((r) => {
    if (r.url === '/api/v1/auth/refresh') { fresh = true; return [200, { accessToken: 'AT2', refreshToken: 'RT2' }]; }
    if (r.headers.authorization === 'Bearer AT2') return [200, { email: 'a@b.co' }];
    return [401, { code: 'UNAUTHORIZED', detail: 'expired' }];
  });
  const e = env();
  try {
    fs.writeFileSync(path.join(e.dir, 'config.json'), JSON.stringify({ current: 'default', profiles: { default: { url: m.url, accessToken: 'AT', refreshToken: 'RT' } } }));
    assert.equal(await run(['whoami'], e.io), 0);
    assert.ok(fresh);
    assert.equal(JSON.parse(fs.readFileSync(path.join(e.dir, 'config.json'))).profiles.default.refreshToken, 'RT2');
  } finally {
    m.close();
  }
});

test('login surfaces MFA requirement and wrong-password errors', async () => {
  const m = await mock(() => [401, { code: 'UNAUTHORIZED', detail: 'MFA_REQUIRED' }]);
  const e = env();
  process.env.INFRALIO_PASSWORD = 'pw';
  try {
    assert.equal(await run(['login', '--url', m.url, '--email', 'a@b.co'], e.io), 1);
    assert.match(e.err.join('\n'), /--totp/);
  } finally {
    delete process.env.INFRALIO_PASSWORD;
    m.close();
  }
});

test('data plane commands use INFRALIO_API_KEY; cache get miss exits 1', async () => {
  const m = await mock((r) => (r.url.endsWith('/nope') ? [404, { code: 'NOT_FOUND', detail: 'x' }] : r.method === 'PUT' ? [200, {}] : [200, { key: 'k', value: 'v' }]));
  const e = env();
  process.env.INFRALIO_API_KEY = 'nxk_k'; process.env.INFRALIO_URL = m.url;
  try {
    assert.equal(await run(['cache', 'set', 'k', 'v', '--ttl', '5'], e.io), 0);
    assert.deepEqual(m.seen[0].body, { value: 'v', ttlSeconds: 5 });
    assert.equal(m.seen[0].headers.authorization, 'Bearer nxk_k');
    assert.equal(await run(['cache', 'get', 'k'], e.io), 0);
    assert.equal(e.out.at(-1), 'v');
    assert.equal(await run(['cache', 'get', 'nope'], e.io), 1);
  } finally {
    delete process.env.INFRALIO_API_KEY; delete process.env.INFRALIO_URL;
    m.close();
  }
});

test('commands fail clearly without login / API key / valid JSON', async () => {
  const e = env();
  assert.equal(await run(['projects'], e.io), 1);
  assert.match(e.err.at(-1), /Not logged in/);
  assert.equal(await run(['cache', 'get', 'k'], e.io), 1);
  assert.match(e.err.at(-1), /No API key/);
  process.env.INFRALIO_API_KEY = 'k';
  assert.equal(await run(['db', 'query', '{bad'], e.io), 1);
  assert.match(e.err.at(-1), /valid JSON/);
  delete process.env.INFRALIO_API_KEY;
});

test('new scaffolds a template and refuses non-empty dirs and unknown names', async () => {
  const e = env();
  const dest = path.join(e.dir, 'app');
  assert.equal(await run(['new', 'node-api', dest], e.io), 0);
  assert.ok(fs.existsSync(path.join(dest, 'src/server.js')));
  assert.equal(await run(['new', 'node-api', dest], e.io), 1);
  assert.match(e.err.at(-1), /non-empty/);
  assert.equal(await run(['new', '../etc', path.join(e.dir, 'x')], e.io), 1);
  assert.match(e.err.at(-1), /Unknown template/);
});

test('unknown command exits 2', async () => {
  const e = env();
  assert.equal(await run(['bogus'], e.io), 2);
});
