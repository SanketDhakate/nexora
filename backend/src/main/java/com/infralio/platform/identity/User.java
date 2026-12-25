package com.infralio.platform.identity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {
    @Id private UUID id;
    @Column(nullable = false) private String email;
    @Column(name = "password_hash") private String passwordHash;
    @Column(name = "display_name", nullable = false) private String displayName;
    @Column(nullable = false) private String status = "ACTIVE";
    @Column(name = "failed_logins", nullable = false) private int failedLogins;
    @Column(name = "locked_until") private Instant lockedUntil;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false) private Instant updatedAt = Instant.now();

    protected User() {}

    public User(String email, String passwordHash, String displayName) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
    }

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getDisplayName() { return displayName; }
    public boolean isActive() { return "ACTIVE".equals(status); }
    public int getFailedLogins() { return failedLogins; }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setPasswordHash(String h) { this.passwordHash = h; this.updatedAt = Instant.now(); }
    public void setFailedLogins(int n) { this.failedLogins = n; }
    public void setLockedUntil(Instant t) { this.lockedUntil = t; }
}
