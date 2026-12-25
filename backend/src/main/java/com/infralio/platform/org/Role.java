package com.infralio.platform.org;

/** Ordered by privilege. Org-level RBAC; checked server-side on every tenant-scoped call. */
public enum Role {
    VIEWER(0), DEVELOPER(1), ADMIN(2), OWNER(3);

    private final int rank;
    Role(int rank) { this.rank = rank; }
    public boolean atLeast(Role other) { return this.rank >= other.rank; }
}
