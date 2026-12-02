package com.ainodes.modules.identity.infrastructure.persistence;

import com.ainodes.modules.identity.domain.TeamWorkspace;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.*;

public interface TeamWorkspaceRepository extends JpaRepository<TeamWorkspace, String> {
    List<TeamWorkspace> findByStatusOrderByCreatedAtAsc(String status);
    Optional<TeamWorkspace> findByCreatedByAccountIdAndCreateRequestId(String accountId, String requestId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from TeamWorkspace w where w.id = :id")
    Optional<TeamWorkspace> findLockedById(@Param("id") String id);
}
