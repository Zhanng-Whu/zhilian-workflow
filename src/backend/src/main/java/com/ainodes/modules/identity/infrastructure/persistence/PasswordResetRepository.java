package com.ainodes.modules.identity.infrastructure.persistence;

import com.ainodes.modules.identity.domain.PasswordReset;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.*;

public interface PasswordResetRepository extends JpaRepository<PasswordReset, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PasswordReset r where r.tokenHash = :hash")
    Optional<PasswordReset> findLockedByTokenHash(@Param("hash") String hash);
    List<PasswordReset> findByAccountIdAndStatus(String accountId, String status);
    List<PasswordReset> findTop100ByStatusOrderByCreatedAtAsc(String status);
}
