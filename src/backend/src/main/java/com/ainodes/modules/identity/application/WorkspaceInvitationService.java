package com.ainodes.modules.identity.application;
import com.ainodes.modules.identity.domain.*;
import com.ainodes.modules.identity.infrastructure.persistence.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class WorkspaceInvitationService {
    private final WorkspaceInvitationRepository invitations;
    private final WorkspaceMemberRepository members;
    private final AccountRepository accounts;
    private final TeamWorkspaceRepository workspaces;
    private final WorkspaceAccessService access;
    private final AuditService audit;
    private final ObjectProvider<AccountRelationshipPolicy> relationships;
    public WorkspaceInvitationService(WorkspaceInvitationRepository invitations,WorkspaceMemberRepository members,AccountRepository accounts,
                                     TeamWorkspaceRepository workspaces,WorkspaceAccessService access,AuditService audit,ObjectProvider<AccountRelationshipPolicy> relationships) {
        this.invitations=invitations;this.members=members;this.accounts=accounts;this.workspaces=workspaces;this.access=access;this.audit=audit;this.relationships=relationships;
    }
    public record InvitationView(String id,String workspaceId,String workspaceName,String inviterAccountId,String inviterName,
                                 String targetAccountId,String targetName,String role,Set<String> capabilities,String status,
                                 LocalDateTime createdAt,LocalDateTime expiresAt,LocalDateTime respondedAt) {}
    @Transactional
    public InvitationView invite(String workspaceId,String actorId,String username,String role,Collection<String> grants,String requestId,Integer expiresInDays) {
        access.lockWorkspace(workspaceId);
        String desired=WorkspaceAccessService.validateRole(role);
        access.validateInvitationGrant(workspaceId,actorId,desired,grants);
        // Expired requests no longer consume the pending quota or block a new invite.
        for(WorkspaceInvitation pending:invitations.findByWorkspaceIdAndStatus(workspaceId,"PENDING")) expire(pending);
        invitations.flush();
        Account target=accounts.findByUsernameIgnoreCase(username==null?"":username.trim()).filter(Account::isEnabled)
            .orElseThrow(() -> WorkspaceAccessService.bad("未找到可邀请的登录账户"));
        requireNotBlocked(actorId,target.getId());
        String encoded=CapabilityPolicy.encode(desired,grants);
        if (requestId!=null) {
            WorkspaceAccessService.validateRequestId(requestId);
            Optional<WorkspaceInvitation> retry=invitations.findByWorkspaceIdAndInviterAccountIdAndRequestId(workspaceId,actorId,requestId);
            if(retry.isPresent()) {
                WorkspaceInvitation old=retry.get();
                if(!old.getTargetAccountId().equals(target.getId()) || !old.getRole().equals(desired) || !Objects.equals(old.getCapabilitiesJson(),encoded)) throw WorkspaceAccessService.conflict("requestId 已用于不同的邀请");
                expire(old);return view(old);
            }
        }
        if(members.findByWorkspaceIdAndAccountId(workspaceId,target.getId()).isPresent()) throw WorkspaceAccessService.conflict("该账户已加入组织");
        Optional<WorkspaceInvitation> pending=invitations.findByWorkspaceIdAndTargetAccountIdAndStatus(workspaceId,target.getId(),"PENDING");
        if(pending.isPresent()) {
            WorkspaceInvitation old=pending.get();expire(old);
            if("PENDING".equals(old.getStatus())) {
                if(old.getInviterAccountId().equals(actorId) && old.getRole().equals(desired) && Objects.equals(old.getCapabilitiesJson(),encoded)) return view(old);
                throw WorkspaceAccessService.conflict("该账户已有待处理的邀请，请先撤销旧邀请");
            }
            invitations.flush();
        }
        int days=expiresInDays==null?7:expiresInDays;
        if(days<1 || days>14) throw WorkspaceAccessService.bad("邀请有效期需为 1–14 天");
        if(invitations.countByWorkspaceIdAndStatus(workspaceId,"PENDING")>=50) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"请先处理现有待接受邀请");
        WorkspaceInvitation invitation=new WorkspaceInvitation();invitation.setId(UUID.randomUUID().toString());invitation.setWorkspaceId(workspaceId);
        invitation.setInviterAccountId(actorId);invitation.setTargetAccountId(target.getId());invitation.setRole(desired);invitation.setCapabilitiesJson(encoded);
        invitation.setRequestId(requestId);invitation.setExpiresAt(LocalDateTime.now().plusDays(days));invitation=invitations.save(invitation);
        audit.recordOrganization(workspaceId,actorId,"invitation.created","INVITATION",invitation.getId(),Map.of("targetAccountId",target.getId(),"role",desired));
        return view(invitation);
    }
    @Transactional
    public List<InvitationView> inbox(String actorId,String status) {
        access.requireEnabledAccount(actorId);
        if(status!=null && !Set.of("PENDING","ACCEPTED","DECLINED","EXPIRED","REVOKED").contains(status)) throw WorkspaceAccessService.bad("无效的邀请状态");
        // Expiry is computed in the response; never save a stale inbox entity over a simultaneous accept.
        return invitations.findTop100ByTargetAccountIdOrderByCreatedAtDesc(actorId).stream()
            .map(this::view).filter(i -> status==null || status.equals(i.status())).toList();
    }
    @Transactional(readOnly=true)
    public List<InvitationView> listOrganization(String workspaceId,String actorId) {
        access.requireManager(workspaceId,actorId);
        return invitations.findTop100ByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream().map(this::view).toList();
    }
    @Transactional(noRollbackFor=InvitationExpiredException.class)
    public InvitationView accept(String invitationId,String actorId) {
        WorkspaceInvitation invitation=lockTargetInvitation(invitationId,actorId);
        if("ACCEPTED".equals(invitation.getStatus())) return view(invitation); // Never recreate a removed membership on retry.
        requirePending(invitation);
        access.requireEnabledAccount(actorId);
        Set<String> grants=grants(invitation);
        access.validateInvitationGrant(invitation.getWorkspaceId(),invitation.getInviterAccountId(),invitation.getRole(),grants);
        requireNotBlocked(actorId,invitation.getInviterAccountId());
        if(members.findByWorkspaceIdAndAccountId(invitation.getWorkspaceId(),actorId).isPresent()) throw WorkspaceAccessService.conflict("该账户已加入组织，请重新确认成员权限");
        access.addMembership(invitation.getWorkspaceId(),actorId,invitation.getRole(),invitation.getCapabilitiesJson());
        transition(invitation,"ACCEPTED",actorId);
        return view(invitation);
    }
    @Transactional(noRollbackFor=InvitationExpiredException.class)
    public InvitationView decline(String invitationId,String actorId) {
        WorkspaceInvitation invitation=lockTargetInvitation(invitationId,actorId);
        if("DECLINED".equals(invitation.getStatus())) return view(invitation);
        requirePending(invitation);transition(invitation,"DECLINED",actorId);return view(invitation);
    }
    @Transactional(noRollbackFor=InvitationExpiredException.class)
    public InvitationView revoke(String workspaceId,String invitationId,String actorId) {
        access.lockWorkspace(workspaceId);access.requireManager(workspaceId,actorId);
        WorkspaceInvitation invitation=invitations.findLockedById(invitationId).filter(i -> workspaceId.equals(i.getWorkspaceId())).orElseThrow(WorkspaceAccessService::forbidden);
        if("REVOKED".equals(invitation.getStatus())) return view(invitation);
        requirePending(invitation);transition(invitation,"REVOKED",actorId);return view(invitation);
    }
    private WorkspaceInvitation lockTargetInvitation(String id,String actorId) {
        access.requireEnabledAccount(actorId);
        String workspaceId=invitations.findWorkspaceIdForTarget(id,actorId).orElseThrow(WorkspaceAccessService::forbidden);
        access.lockWorkspace(workspaceId);
        return invitations.findLockedById(id).filter(i -> actorId.equals(i.getTargetAccountId())).orElseThrow(WorkspaceAccessService::forbidden);
    }
    private void requirePending(WorkspaceInvitation invitation) {
        expire(invitation);
        if("EXPIRED".equals(invitation.getStatus())) throw new InvitationExpiredException();
        if(!"PENDING".equals(invitation.getStatus())) throw WorkspaceAccessService.conflict("邀请已处理或撤销");
    }
    private void expire(WorkspaceInvitation invitation) {
        if("PENDING".equals(invitation.getStatus()) && !invitation.getExpiresAt().isAfter(LocalDateTime.now())) transition(invitation,"EXPIRED",null);
    }
    private void transition(WorkspaceInvitation invitation,String status,String actorId) {
        invitation.setStatus(status);invitation.setRespondedAt(LocalDateTime.now());invitations.save(invitation);
        audit.recordOrganization(invitation.getWorkspaceId(),actorId,"invitation."+status.toLowerCase(Locale.ROOT),"INVITATION",invitation.getId(),Map.of("targetAccountId",invitation.getTargetAccountId()));
    }
    private void requireNotBlocked(String a,String b) {
        if(relationships.orderedStream().anyMatch(policy -> policy.isBlocked(a,b))) throw WorkspaceAccessService.forbidden();
    }
    private Set<String> grants(WorkspaceInvitation invitation) {
        WorkspaceMember draft=new WorkspaceMember();draft.setRole(invitation.getRole());draft.setCapabilitiesJson(invitation.getCapabilitiesJson());return CapabilityPolicy.effective(draft);
    }
    private InvitationView view(WorkspaceInvitation i) {
        String state="PENDING".equals(i.getStatus()) && !i.getExpiresAt().isAfter(LocalDateTime.now())?"EXPIRED":i.getStatus();
        return new InvitationView(i.getId(),i.getWorkspaceId(),workspaces.findById(i.getWorkspaceId()).map(TeamWorkspace::getName).orElse("已移除的组织"),i.getInviterAccountId(),accounts.findById(i.getInviterAccountId()).map(Account::getName).orElse("已停用账户"),i.getTargetAccountId(),accounts.findById(i.getTargetAccountId()).map(Account::getName).orElse("已停用账户"),i.getRole(),grants(i),state,i.getCreatedAt(),i.getExpiresAt(),i.getRespondedAt());
    }
    public static final class InvitationExpiredException extends ResponseStatusException {
        public InvitationExpiredException(){super(HttpStatus.CONFLICT,"邀请已过期，请联系组织重新邀请");}
    }
}
