package com.infralio.platform.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Modifying
    @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.familyId = :family and t.revokedAt is null")
    void revokeFamily(UUID family);

    @Modifying
    @Query("update RefreshToken t set t.revokedAt = current_timestamp where t.userId = :user and t.revokedAt is null")
    void revokeAllForUser(UUID user);
}
