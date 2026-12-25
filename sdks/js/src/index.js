/**
 * Infralio JavaScript SDK. Zero dependencies; uses the platform `fetch` (Node 18+, browsers, Deno, Bun).
 * Never ship an API key with write scopes to a browser — use a key limited to the scopes the client needs.
 */

export class InfralioError extends Error {
  constructor(status, code, message, fieldErrors) {
    super(message);
    this.name = 'InfralioError';
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

const enc = encodeURIComponent;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const backoff = (n) => Math.min(200 * 2 ** n, 2000);

export class Infralio {
  /** @param {{apiKey: string, baseUrl?: string, fetch?: typeof fetch, timeoutMs?: number, retries?: number}} opts */
  constructor(opts) {
    if (!opts || !opts.apiKey) throw new TypeError('apiKey is required');
    this.apiKey = opts.apiKey;
    this.baseUrl = (opts.baseUrl ?? 'http://localhost:8080').replace(/\/+$/, '');
    this._fetch = opts.fetch ?? globalThis.fetch;
    this.timeoutMs = opts.timeoutMs ?? 30000;
    this.retries = opts.retries ?? 2;
    this.db = new Db(this);
    this.cache = new Cache(this);
    this.storage = new Storage(this);
    this.realtime = new Realtime(this);
    this.notifications = new Notifications(this);
    this.workflows = new Workflows(this);
    this.events = new Events(this);
    this.errors = new Errors(this);
    this.secrets = new Secrets(this);
    this.auth = new Auth(this);
    this.ai = new Ai(this);
  }

  /** @internal Retries idempotent methods (GET/PUT/DELETE) on network errors and 502/503/429; POST is retried only on 429. */
  async _request(method, path, { body, query, raw, headers } = {}) {
    const url = new URL(this.baseUrl + path);
    for (const [k, v] of Object.entries(query ?? {})) if (v !== undefined && v !== null) url.searchParams.set(k, String(v));
    const idempotent = method === 'GET' || method === 'PUT' || method === 'DELETE';
    let attempt = 0;
    for (;;) {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), this.timeoutMs);
      let res;
      try {
        const isForm = typeof FormData !== 'undefined' && body instanceof FormData;
        res = await this._fetch(url, {
          method,
          headers: { Authorization: `Bearer ${this.apiKey}`, ...(body !== undefined && !isForm ? { 'Content-Type': 'application/json' } : {}), ...headers },
          body: body === undefined ? undefined : isForm ? body : JSON.stringify(body),
          signal: ctrl.signal,
        });
      } catch (e) {
        clearTimeout(timer);
        if (idempotent && attempt < this.retries) { await sleep(backoff(attempt++)); continue; }
        throw new InfralioError(0, 'NETWORK_ERROR', e?.name === 'AbortError' ? 'Request timed out' : String(e?.message ?? e));
      }
      clearTimeout(timer);
      if (res.ok) {
        if (raw) return res;
        if (res.status === 204) return undefined;
        const text = await res.text();
        return text ? JSON.parse(text) : undefined;
      }
      const retryable = (res.status === 503 || res.status === 502) ? idempotent : res.status === 429;
      if (retryable && attempt < this.retries) {
        const ra = Number(res.headers.get('Retry-After'));
        await sleep(Number.isFinite(ra) && ra > 0 ? Math.min(ra * 1000, 10000) : backoff(attempt++));
        continue;
      }
      let err = {};
      try { err = await res.json(); } catch { /* non-JSON error body */ }
      throw new InfralioError(res.status, err.code ?? `HTTP_${res.status}`, err.detail ?? res.statusText, err.errors);
    }
  }
}

class Db {
  constructor(c) { this.c = c; }
  /** Raw request through the Smart Router: {target, operation, filter, values, limit, statement, params, command}. */
  query(request) { return this.c._request('POST', '/data/v1/db/query', { body: request }); }
  select(target, { filter, limit } = {}) { return this.query({ target, operation: 'SELECT', filter, limit }); }
  insert(target, values) { return this.query({ target, operation: 'INSERT', values }); }
  update(target, filter, values) { return this.query({ target, operation: 'UPDATE', filter, values }); }
  delete(target, filter) { return this.query({ target, operation: 'DELETE', filter }); }
  sql(statement, params = []) { return this.query({ operation: 'RAW_READ', statement, params }); }
  exec(statement, params = []) { return this.query({ operation: 'RAW_WRITE', statement, params }); }
}

class Cache {
  constructor(c) { this.c = c; }
  /** @returns {Promise<string|null>} null when the key does not exist */
  async get(key) {
    try { return (await this.c._request('GET', `/data/v1/cache/${enc(key)}`)).value; }
    catch (e) { if (e instanceof InfralioError && e.status === 404) return null; throw e; }
  }
  set(key, value, ttlSeconds) { return this.c._request('PUT', `/data/v1/cache/${enc(key)}`, { body: { value, ttlSeconds } }); }
  delete(key) { return this.c._request('DELETE', `/data/v1/cache/${enc(key)}`); }
}

class Storage {
  constructor(c) { this.c = c; }
  /** @param {Blob|Uint8Array|string} data */
  upload(key, data, { contentType = 'application/octet-stream' } = {}) {
    const form = new FormData();
    const blob = data instanceof Blob ? data : new Blob([data], { type: contentType });
    form.append('file', blob, key.split('/').pop() || 'file');
    return this.c._request('POST', '/data/v1/storage/objects', { query: { key }, body: form });
  }
  list(prefix) { return this.c._request('GET', '/data/v1/storage/objects', { query: { prefix } }); }
  async download(key) { return new Uint8Array(await (await this.c._request('GET', '/data/v1/storage/object', { query: { key }, raw: true })).arrayBuffer()); }
  delete(key) { return this.c._request('DELETE', '/data/v1/storage/object', { query: { key } }); }
  /** @returns {Promise<{url: string, expiresAt: string}>} `url` is relative to baseUrl */
  signedUrl(key, expiresInSeconds = 3600) { return this.c._request('POST', '/data/v1/storage/signed-url', { body: { key, expiresInSeconds } }); }
}

class Realtime {
  constructor(c) { this.c = c; }
  publish(channel, data) { return this.c._request('POST', '/data/v1/realtime/publish', { body: { channel, data } }); }
  /** WebSocket URL (API key as query parameter; use a key scoped realtime:subscribe only for clients). */
  url() { return this.c.baseUrl.replace(/^http/, 'ws') + `/ws?apiKey=${enc(this.c.apiKey)}`; }
  /** Opens a socket with the global WebSocket (browsers, Node 22+) or the one you pass. */
  connect(WebSocketImpl = globalThis.WebSocket) {
    if (!WebSocketImpl) throw new Error('No WebSocket implementation available; pass one to connect()');
    const socket = new WebSocketImpl(this.url());
    const send = (o) => socket.send(JSON.stringify(o));
    return { socket, subscribe: (channel) => send({ type: 'subscribe', channel }), publish: (channel, data) => send({ type: 'publish', channel, data }), close: () => socket.close() };
  }
}

class Notifications {
  constructor(c) { this.c = c; }
  /** @param {{channel: 'EMAIL'|'SMS'|'PUSH', to: string, template?: string, subject?: string, body?: string, vars?: Record<string,string>}} msg */
  send(msg) { return this.c._request('POST', '/data/v1/notifications/send', { body: msg }); }
}

class Workflows {
  constructor(c) { this.c = c; }
  run(workflowId, payload = {}) { return this.c._request('POST', `/data/v1/workflows/${enc(workflowId)}/run`, { body: payload }); }
}

class Events {
  constructor(c) { this.c = c; }
  publish(name, payload = {}) { return this.c._request('POST', '/data/v1/events', { body: { name, payload } }); }
}

class Errors {
  constructor(c) { this.c = c; }
  report(error, context) {
    const e = error instanceof Error ? error : new Error(String(error));
    return this.c._request('POST', '/data/v1/errors', { body: { message: e.message, stack: e.stack, level: 'ERROR', context } });
  }
}

class Secrets {
  constructor(c) { this.c = c; }
  async get(name) { return (await this.c._request('GET', `/data/v1/secrets/${enc(name)}`)).value; }
}

class Auth {
  constructor(c) { this.c = c; }
  signUp(email, password, displayName) { return this.c._request('POST', '/data/v1/auth/signup', { body: { email, password, displayName } }); }
  signIn(email, password) { return this.c._request('POST', '/data/v1/auth/signin', { body: { email, password } }); }
  /** Validates a project-user access token issued by signUp/signIn. */
  verify(token) { return this.c._request('POST', '/data/v1/auth/verify', { body: { token } }); }
}

class Ai {
  constructor(c) { this.c = c; }
  chat(req) { return this.c._request('POST', '/data/v1/ai/chat', { body: req }); }
  embed(input, provider) { return this.c._request('POST', '/data/v1/ai/embeddings', { body: { input: Array.isArray(input) ? input : [input], provider } }); }
  ingest(text, { collection, metadata, provider } = {}) { return this.c._request('POST', '/data/v1/ai/documents', { body: { text, collection, metadata, provider } }); }
  search(query, { collection, topK, answer, provider } = {}) { return this.c._request('POST', '/data/v1/ai/documents/query', { body: { query, collection, topK, answer, provider } }); }
}

export default Infralio;
