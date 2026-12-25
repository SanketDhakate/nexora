export class InfralioError extends Error {
  status: number; code: string; fieldErrors?: Record<string, string>;
}
export interface InfralioOptions { apiKey: string; baseUrl?: string; fetch?: typeof fetch; timeoutMs?: number; retries?: number }
export interface DbRequest { target?: string; operation: 'SELECT' | 'INSERT' | 'UPDATE' | 'DELETE' | 'RAW_READ' | 'RAW_WRITE' | 'COMMAND'; filter?: Record<string, unknown>; values?: Record<string, unknown>; limit?: number; statement?: string; params?: unknown[]; command?: string[] }
export interface DbResult { data: unknown; rule: string; connectionId: string; cached: boolean; failover: boolean; latencyMs: number }
export interface StorageObject { key: string; size: number; contentType: string | null; createdAt: string }
export interface AuthSession { accessToken: string; expiresInSeconds: number; user: { id: string; email: string } }
export interface ChatMessage { role: 'system' | 'user' | 'assistant'; content: string }
export interface ChatResult { content: string; model: string; usage: { promptTokens: number; completionTokens: number } }

export class Infralio {
  constructor(opts: InfralioOptions);
  db: { query(r: DbRequest): Promise<DbResult>; select(target: string, o?: { filter?: Record<string, unknown>; limit?: number }): Promise<DbResult>; insert(target: string, values: Record<string, unknown>): Promise<DbResult>; update(target: string, filter: Record<string, unknown>, values: Record<string, unknown>): Promise<DbResult>; delete(target: string, filter: Record<string, unknown>): Promise<DbResult>; sql(statement: string, params?: unknown[]): Promise<DbResult>; exec(statement: string, params?: unknown[]): Promise<DbResult> };
  cache: { get(key: string): Promise<string | null>; set(key: string, value: string, ttlSeconds?: number): Promise<void>; delete(key: string): Promise<void> };
  storage: { upload(key: string, data: Blob | Uint8Array | string, o?: { contentType?: string }): Promise<StorageObject>; list(prefix?: string): Promise<StorageObject[]>; download(key: string): Promise<Uint8Array>; delete(key: string): Promise<void>; signedUrl(key: string, expiresInSeconds?: number): Promise<{ url: string; expiresAt: string }> };
  realtime: { publish(channel: string, data: unknown): Promise<{ delivered: number }>; url(): string; connect(ws?: unknown): { socket: unknown; subscribe(c: string): void; publish(c: string, d: unknown): void; close(): void } };
  notifications: { send(m: { channel: 'EMAIL' | 'SMS' | 'PUSH'; to: string; template?: string; subject?: string; body?: string; vars?: Record<string, string> }): Promise<{ id: string; status: string }> };
  workflows: { run(id: string, payload?: unknown): Promise<{ executionId: string; status: string }> };
  events: { publish(name: string, payload?: Record<string, unknown>): Promise<{ accepted: boolean }> };
  errors: { report(error: unknown, context?: Record<string, unknown>): Promise<{ fingerprint: string }> };
  secrets: { get(name: string): Promise<string> };
  auth: { signUp(email: string, password: string, displayName?: string): Promise<AuthSession>; signIn(email: string, password: string): Promise<AuthSession>; verify(token: string): Promise<{ valid: boolean; userId: string; email: string }> };
  ai: { chat(r: { messages: ChatMessage[]; provider?: string; model?: string; maxTokens?: number; temperature?: number }): Promise<ChatResult>; embed(input: string | string[], provider?: string): Promise<{ embeddings: number[][]; dimensions: number }>; ingest(text: string, o?: { collection?: string; metadata?: unknown; provider?: string }): Promise<{ collection: string; chunks: number }>; search(query: string, o?: { collection?: string; topK?: number; answer?: boolean; provider?: string }): Promise<{ matches: { id: string; score: number; content: string; metadata: unknown }[]; answer?: string }> };
}
export default Infralio;
