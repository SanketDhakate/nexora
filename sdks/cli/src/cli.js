import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';
import { Infralio, InfralioError } from '@infralio/sdk';
import * as config from './config.js';

const HELP = `Infralio command line

Usage: infralio <command>

Auth & context
  login --url <baseUrl> --email <e> [--profile <name>] [--totp <code>]   (password: INFRALIO_PASSWORD or prompt)
  logout                      whoami
  use <org-id> <project-id>   set default org/project for the profile
  profiles                    list profiles

Console (needs login)
  orgs                        projects
  keys list                   keys create <name> --scopes a,b,c [--expires-days N]   keys revoke <id>
  deploy --env <env-id> --version <v> [--sha <sha>] [--ref <ref>]    deployments    rollback <deployment-id>

Data plane (needs an API key: INFRALIO_API_KEY or --api-key)
  db query '<json request>'   cache get|set|del <key> [value] [--ttl s]
  storage ls [prefix]         storage put <key> <file>   storage get <key> <outfile>   storage rm <key>
  events publish <name> [json]   workflow run <id> [json]

Scaffolding
  new <template> <dir>        templates: node-api, python-api

Global flags: --profile <name>  --json (raw JSON output)  --org <id>  --project <id>  --help
`;

export function parseArgs(argv) {
  const flags = {}; const pos = [];
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a.startsWith('--')) {
      const [k, inline] = a.slice(2).split(/=(.*)/s, 2);
      if (inline !== undefined) flags[k] = inline;
      else if (i + 1 < argv.length && !argv[i + 1].startsWith('--')) flags[k] = argv[++i];
      else flags[k] = true;
    } else pos.push(a);
  }
  return { flags, pos };
}

async function prompt(question, hidden) {
  const rl = readline.createInterface({ input: process.stdin, output: process.stderr, terminal: true });
  if (hidden) rl._writeToOutput = () => {};
  process.stderr.write(question);
  const answer = await new Promise((r) => rl.question('', r));
  rl.close();
  if (hidden) process.stderr.write('\n');
  return answer;
}

/** Console API client with transparent refresh-token rotation. */
async function consoleCall(cfg, prof, name, method, p, body) {
  const doFetch = (token) => fetch(prof.url + '/api/v1' + p, {
    method,
    headers: { ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  let res = await doFetch(prof.accessToken);
  if (res.status === 401 && prof.refreshToken) {
    const r = await fetch(prof.url + '/api/v1/auth/refresh', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ refreshToken: prof.refreshToken }) });
    if (!r.ok) throw new InfralioError(401, 'SESSION_EXPIRED', 'Session expired. Run `infralio login` again.');
    const t = await r.json();
    prof.accessToken = t.accessToken; prof.refreshToken = t.refreshToken;
    config.save(cfg);
    res = await doFetch(prof.accessToken);
  }
  if (!res.ok) {
    let e = {}; try { e = await res.json(); } catch { /* ignore */ }
    throw new InfralioError(res.status, e.code ?? `HTTP_${res.status}`, e.detail ?? res.statusText, e.errors);
  }
  const text = await res.text();
  return text ? JSON.parse(text) : undefined;
}

function table(rows, cols) {
  if (!rows.length) return '(none)';
  const w = cols.map((c) => Math.max(c.length, ...rows.map((r) => String(r[c] ?? '').length)));
  const line = (vals) => vals.map((v, i) => String(v ?? '').padEnd(w[i])).join('  ').trimEnd();
  return [line(cols), line(w.map((n) => '-'.repeat(n))), ...rows.map((r) => line(cols.map((c) => r[c])))].join('\n');
}

const TEMPLATES = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'templates');

function copyTemplate(name, dest) {
  const src = path.join(TEMPLATES, name);
  if (!/^[a-z0-9-]+$/.test(name) || !fs.existsSync(src)) throw new Error(`Unknown template "${name}" (available: ${fs.readdirSync(TEMPLATES).join(', ')})`);
  if (fs.existsSync(dest) && fs.readdirSync(dest).length) throw new Error(`Refusing to write into non-empty directory ${dest}`);
  fs.cpSync(src, dest, { recursive: true });
}

export async function run(argv, io = { out: (s) => console.log(s), err: (s) => console.error(s) }) {
  const { flags, pos } = parseArgs(argv);
  const [cmd, sub, ...rest] = pos;
  if (!cmd || flags.help || cmd === 'help') { io.out(HELP); return 0; }
  const json = !!flags.json;
  const show = (data, cols) => io.out(json || !cols ? JSON.stringify(data, null, 2) : table(data, cols));
  const cfg = config.load();
  const profName = flags.profile || cfg.current || 'default';

  const needLogin = () => {
    const p = cfg.profiles[profName];
    if (!p?.accessToken) throw new Error('Not logged in — run `infralio login --url <baseUrl> --email <email>`');
    return p;
  };
  const scope = (p) => {
    const org = flags.org || p.org, project = flags.project || p.project;
    if (!org || !project) throw new Error('No default project — run `infralio use <org-id> <project-id>` or pass --org/--project');
    return `/orgs/${org}/projects/${project}`;
  };
  const sdk = () => {
    const p = cfg.profiles[profName];
    const apiKey = flags['api-key'] || process.env.INFRALIO_API_KEY || p?.apiKey;
    if (!apiKey) throw new Error('No API key. Set INFRALIO_API_KEY, pass --api-key, or store one with `infralio keys use <key>`.');
    return new Infralio({ apiKey, baseUrl: flags.url || process.env.INFRALIO_URL || p?.url || 'http://localhost:8080' });
  };
  const parseJson = (s, what) => { try { return JSON.parse(s); } catch { throw new Error(`${what} must be valid JSON`); } };

  try {
    switch (cmd) {
      case 'login': {
        const url = String(flags.url || process.env.INFRALIO_URL || 'http://localhost:8080').replace(/\/+$/, '');
        const email = flags.email || (await prompt('Email: '));
        const password = process.env.INFRALIO_PASSWORD || (await prompt('Password: ', true));
        const res = await fetch(url + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password, totpCode: typeof flags.totp === 'string' ? flags.totp : undefined }) });
        if (!res.ok) {
          const e = await res.json().catch(() => ({}));
          if (e.detail === 'MFA_REQUIRED' || e.code === 'MFA_REQUIRED') throw new Error('MFA is enabled — re-run with --totp <code>');
          throw new Error(e.detail || `Login failed (HTTP ${res.status})`);
        }
        const t = await res.json();
        cfg.profiles[profName] = { ...(cfg.profiles[profName] || {}), url, email, accessToken: t.accessToken, refreshToken: t.refreshToken };
        cfg.current = profName;
        config.save(cfg);
        io.out(`Logged in as ${t.user?.email ?? email} (profile "${profName}")`);
        return 0;
      }
      case 'logout': {
        const p = cfg.profiles[profName];
        if (p?.refreshToken) await fetch(p.url + '/api/v1/auth/logout', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ refreshToken: p.refreshToken }) }).catch(() => {});
        if (p) { delete p.accessToken; delete p.refreshToken; config.save(cfg); }
        io.out('Logged out');
        return 0;
      }
      case 'whoami': show(await consoleCall(cfg, needLogin(), profName, 'GET', '/me')); return 0;
      case 'profiles': show(Object.keys(cfg.profiles).map((n) => ({ name: n, current: n === cfg.current ? '*' : '', url: cfg.profiles[n].url, email: cfg.profiles[n].email })), ['name', 'current', 'url', 'email']); return 0;
      case 'use': {
        const p = needLogin();
        if (!sub || !rest[0]) throw new Error('Usage: infralio use <org-id> <project-id>');
        p.org = sub; p.project = rest[0]; config.save(cfg);
        io.out(`Default set to org ${sub}, project ${rest[0]}`);
        return 0;
      }
      case 'orgs': show(await consoleCall(cfg, needLogin(), profName, 'GET', '/orgs'), ['id', 'name', 'slug', 'role']); return 0;
      case 'projects': { const p = needLogin(); const org = flags.org || p.org; if (!org) throw new Error('Pass --org <id> or run `infralio use`'); show(await consoleCall(cfg, p, profName, 'GET', `/orgs/${org}/projects`), ['id', 'name', 'slug']); return 0; }
      case 'keys': {
        const p = needLogin(); const base = scope(p) + '/api-keys';
        if (sub === 'list') { show(await consoleCall(cfg, p, profName, 'GET', base), ['id', 'name', 'prefix', 'scopes', 'lastUsedAt']); return 0; }
        if (sub === 'create') {
          if (!rest[0] || typeof flags.scopes !== 'string') throw new Error('Usage: infralio keys create <name> --scopes database:read,cache:write');
          const r = await consoleCall(cfg, p, profName, 'POST', base, { name: rest[0], scopes: flags.scopes.split(','), expiresInDays: flags['expires-days'] ? Number(flags['expires-days']) : undefined });
          if (json) io.out(JSON.stringify(r, null, 2)); else { io.out(`Created key ${r.key?.id}. The secret is shown ONCE:\n${r.secret}`); }
          return 0;
        }
        if (sub === 'revoke') { if (!rest[0]) throw new Error('Usage: infralio keys revoke <key-id>'); await consoleCall(cfg, p, profName, 'DELETE', `${base}/${rest[0]}`); io.out('Revoked'); return 0; }
        if (sub === 'use') { if (!rest[0]) throw new Error('Usage: infralio keys use <secret>'); const pr = cfg.profiles[profName] ?? (cfg.profiles[profName] = {}); pr.apiKey = rest[0]; config.save(cfg); io.out('API key stored in profile (file mode 0600)'); return 0; }
        throw new Error('Usage: infralio keys list|create|revoke|use');
      }
      case 'deploy': {
        const p = needLogin();
        if (!flags.env || !flags.version) throw new Error('Usage: infralio deploy --env <env-id> --version <v> [--sha <sha>] [--ref <ref>]');
        const r = await consoleCall(cfg, p, profName, 'POST', scope(p) + '/deployments', { environmentId: flags.env, version: flags.version, commitSha: flags.sha, ref: flags.ref });
        io.out(json ? JSON.stringify(r, null, 2) : `Deployment ${r.id} ${r.status}`);
        return 0;
      }
      case 'deployments': { const p = needLogin(); show(await consoleCall(cfg, p, profName, 'GET', scope(p) + '/deployments'), ['id', 'version', 'status', 'environmentName', 'createdAt']); return 0; }
      case 'rollback': { const p = needLogin(); if (!sub) throw new Error('Usage: infralio rollback <deployment-id>'); const r = await consoleCall(cfg, p, profName, 'POST', `${scope(p)}/deployments/${sub}/rollback`); io.out(json ? JSON.stringify(r, null, 2) : `Rollback deployment ${r.id} ${r.status}`); return 0; }
      case 'db': {
        if (sub !== 'query' || !rest[0]) throw new Error("Usage: infralio db query '<json request>'");
        show((await sdk().db.query(parseJson(rest[0], 'request'))));
        return 0;
      }
      case 'cache': {
        const n = sdk();
        if (sub === 'get') { const v = await n.cache.get(rest[0]); if (v === null) { io.err('(not found)'); return 1; } io.out(v); return 0; }
        if (sub === 'set') { if (rest[1] === undefined) throw new Error('Usage: infralio cache set <key> <value> [--ttl seconds]'); await n.cache.set(rest[0], rest[1], flags.ttl ? Number(flags.ttl) : undefined); io.out('OK'); return 0; }
        if (sub === 'del') { await n.cache.delete(rest[0]); io.out('OK'); return 0; }
        throw new Error('Usage: infralio cache get|set|del');
      }
      case 'storage': {
        const n = sdk();
        if (sub === 'ls') { show(await n.storage.list(rest[0]), ['key', 'size', 'contentType']); return 0; }
        if (sub === 'put') { if (!rest[1]) throw new Error('Usage: infralio storage put <key> <file>'); const data = fs.readFileSync(rest[1]); show(await n.storage.upload(rest[0], data)); return 0; }
        if (sub === 'get') { if (!rest[1]) throw new Error('Usage: infralio storage get <key> <outfile>'); fs.writeFileSync(rest[1], await n.storage.download(rest[0])); io.out(`Wrote ${rest[1]}`); return 0; }
        if (sub === 'rm') { await n.storage.delete(rest[0]); io.out('Deleted'); return 0; }
        throw new Error('Usage: infralio storage ls|put|get|rm');
      }
      case 'events': { if (sub !== 'publish' || !rest[0]) throw new Error('Usage: infralio events publish <name> [json]'); show(await sdk().events.publish(rest[0], rest[1] ? parseJson(rest[1], 'payload') : {})); return 0; }
      case 'workflow': { if (sub !== 'run' || !rest[0]) throw new Error('Usage: infralio workflow run <id> [json]'); show(await sdk().workflows.run(rest[0], rest[1] ? parseJson(rest[1], 'payload') : {})); return 0; }
      case 'new': {
        if (!sub || !rest[0]) throw new Error('Usage: infralio new <template> <dir>');
        copyTemplate(sub, rest[0]);
        io.out(`Created ${rest[0]} from template ${sub}. Set INFRALIO_API_KEY and INFRALIO_URL, then see the README inside.`);
        return 0;
      }
      default: io.err(`Unknown command "${cmd}"\n`); io.err(HELP); return 2;
    }
  } catch (e) {
    io.err(e instanceof InfralioError ? `Error ${e.status} ${e.code}: ${e.message}` : `Error: ${e.message}`);
    return 1;
  }
}
