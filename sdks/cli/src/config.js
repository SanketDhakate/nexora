import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

export function configPath() {
  return path.join(process.env.INFRALIO_CONFIG_DIR || path.join(os.homedir(), '.infralio'), 'config.json');
}

export function load() {
  try { return JSON.parse(fs.readFileSync(configPath(), 'utf8')); } catch { return { current: 'default', profiles: {} }; }
}

/** Written with mode 0600: it holds refresh tokens and API keys. */
export function save(cfg) {
  const p = configPath();
  fs.mkdirSync(path.dirname(p), { recursive: true, mode: 0o700 });
  fs.writeFileSync(p, JSON.stringify(cfg, null, 2), { mode: 0o600 });
  fs.chmodSync(p, 0o600);
}

export function profile(cfg, name) {
  return cfg.profiles[name || cfg.current || 'default'];
}
