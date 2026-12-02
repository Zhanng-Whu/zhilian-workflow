package com.ainodes.modules.identity.infrastructure.persistence;

import com.ainodes.modules.identity.domain.AuthSession;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuthSessionRepository extends JpaRepository<AuthSession, String> {
    Optional<AuthSession> findByTokenHash(String tokenHash);
    List<AuthSession> findByAccountIdOrderByCreatedAtDesc(String accountId);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from AuthSession s where s.id=:id and s.accountId=:accountId")
    Optional<AuthSession> findLockedForAccount(@Param("id") String id, @Param("accountId") String accountId);
    @org.springframework.transaction.annotation.Transactional
    @Modifying
    @Query("update AuthSession s set s.lastSeenAt=:seen where s.id=:id and s.revoked=false")
    int touchActiveSession(@Param("id") String id, @Param("seen") LocalDateTime seen);
    long deleteByRevokedTrue();
    long deleteByExpiresAtBefore(LocalDateTime threshold);
    @Modifying
    @Query("update AuthSession s set s.revoked = true where s.accountId = :accountId")
    int revokeAllForAccount(@Param("accountId") String accountId);
}
