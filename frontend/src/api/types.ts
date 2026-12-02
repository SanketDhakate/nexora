export type Role = 'OWNER' | 'ADMIN' | 'DEVELOPER' | 'VIEWER';
export const ROLE_RANK: Record<Role, number> = { VIEWER: 0, DEVELOPER: 1, ADMIN: 2, OWNER: 3 };
export const atLeast = (r: Role | undefined, min: Role) => r !== undefined && ROLE_RANK[r] >= ROLE_RANK[min];

export interface User { id: string; email: string; displayName: string }
export interface AuthResponse { accessToken: string; refreshToken: string; expiresInSeconds: number; user: User }
export interface Org { id: string; name: string; slug: string; role: Role; createdAt: string }
export interface Member { userId: string; email: string; displayName: string; role: Role; joinedAt: string }
export interface Environment { id: string; name: string; kind: string }
export interface Project {
  id: string; organizationId: string; name: string; slug: string; description: string | null;
  region: string; createdAt: string; environments: Environment[];
}
export interface ApiKey {
  id: string; name: string; prefix: string; scopes: string[]; createdAt: string;
  expiresAt: string | null; lastUsedAt: string | null; revokedAt: string | null;
}
export interface ApiKeyCreated { key: ApiKey; secret: string }
export interface AuditEntry {
  id: number; actorUserId: string | null; action: string; targetType: string | null;
  targetId: string | null; ipAddress: string | null; metadata: string; createdAt: string;
}
export interface Overview {
  projects: number; databaseConnections: number; apiKeys: number; members: number;
  apiRequestsThisPeriod: number; cacheHits: number; cacheMisses: number; cacheHitRate: number | null;
  storageBytes: number; storageQuotaBytes: number; projectQuota: number; plan: string;
  recentDeployments: { id: string; projectName: string; version: string; status: string; createdAt: string }[];
  recentActivity: AuditEntry[];
}
export const API_KEY_SCOPES = ['database:read', 'database:write', 'cache:read', 'cache:write', 'storage:read', 'storage:write', 'auth:admin', 'auth:users', 'realtime:publish', 'realtime:subscribe', 'notifications:send', 'workflows:trigger', 'ai:invoke', 'errors:write', 'secrets:read', 'events:publish'] as const;
