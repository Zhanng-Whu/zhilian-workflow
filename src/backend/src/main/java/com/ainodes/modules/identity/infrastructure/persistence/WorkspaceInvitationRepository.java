package com.ainodes.modules.identity.infrastructure.persistence;
import com.ainodes.modules.identity.domain.WorkspaceInvitation;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.*;
public interface WorkspaceInvitationRepository extends JpaRepository<WorkspaceInvitation,String> {
    List<WorkspaceInvitation> findTop100ByTargetAccountIdOrderByCreatedAtDesc(String accountId);
    List<WorkspaceInvitation> findTop100ByWorkspaceIdOrderByCreatedAtDesc(String workspaceId);
    Optional<WorkspaceInvitation> findByWorkspaceIdAndTargetAccountIdAndStatus(String workspaceId,String accountId,String status);
    Optional<WorkspaceInvitation> findByWorkspaceIdAndInviterAccountIdAndRequestId(String workspaceId,String inviterId,String requestId);
    List<WorkspaceInvitation> findByWorkspaceIdAndStatus(String workspaceId,String status);
    long countByWorkspaceIdAndStatus(String workspaceId,String status);
    @Query("select i.workspaceId from WorkspaceInvitation i where i.id=:id and i.targetAccountId=:actorId")
    Optional<String> findWorkspaceIdForTarget(@Param("id") String id,@Param("actorId") String actorId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from WorkspaceInvitation i where i.id=:id")
    Optional<WorkspaceInvitation> findLockedById(@Param("id") String id);
}
