package com.ainodes.modules.identity.infrastructure.persistence;

import com.ainodes.modules.identity.domain.WorkspaceMember;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface WorkspaceMemberRepository extends JpaRepository<WorkspaceMember, String> {
    Optional<WorkspaceMember> findByWorkspaceIdAndAccountId(String workspaceId, String accountId);
    List<WorkspaceMember> findByAccountIdOrderByCreatedAtAsc(String accountId);
    List<WorkspaceMember> findByWorkspaceIdOrderByCreatedAtAsc(String workspaceId);
    long countByWorkspaceIdAndRole(String workspaceId, String role);
}
