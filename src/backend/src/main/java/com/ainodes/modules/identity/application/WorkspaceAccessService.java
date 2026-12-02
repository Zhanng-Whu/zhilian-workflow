package com.ainodes.modules.identity.application;

import com.ainodes.modules.identity.domain.*;
import com.ainodes.modules.identity.infrastructure.persistence.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
public class WorkspaceAccessService {
    private final TeamWorkspaceRepository workspaces;
    private final WorkspaceMemberRepository members;
    private final AccountRepository accounts;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    public WorkspaceAccessService(TeamWorkspaceRepository workspaces, WorkspaceMemberRepository members,
                                  AccountRepository accounts, JdbcTemplate jdbc, AuditService audit) {
        this.workspaces=workspaces; this.members=members; this.accounts=accounts; this.jdbc=jdbc; this.audit=audit;
    }
    public record WorkspaceView(String id, String name, String status, String role, LocalDateTime createdAt,
                                int maxConcurrentTasks, long storageLimitBytes, long modelTokenLimit,
                                String createdByAccountId, String creationSource, String description, String iconUrl,
                                String boardId, Set<String> capabilities, long memberCount) {}
    public record MemberView(String id, String accountId, String name, String username, String email,
                             String role, boolean enabled, LocalDateTime createdAt, Set<String> capabilities) {}
    @Transactional(readOnly=true)
    public List<WorkspaceView> listForAccount(String accountId) { return listForAccount(accountId, false); }
    @Transactional(readOnly=true)
    public List<WorkspaceView> listForAccount(String accountId, boolean includeArchived) {
        requireEnabledAccount(accountId);
        return members.findByAccountIdOrderByCreatedAtAsc(accountId).stream()
            .map(m -> workspaces.findById(m.getWorkspaceId()).filter(w -> "ACTIVE".equals(w.getStatus()) || includeArchived && "ARCHIVED".equals(w.getStatus()))
                .map(w -> view(w,m))).flatMap(Optional::stream).toList();
    }
    @Transactional(readOnly=true)
    public WorkspaceMember requireMember(String workspaceId, String accountId) { return membership(workspaceId,accountId,false); }
    @Transactional(readOnly=true)
    public WorkspaceMember requireMemberIncludingArchived(String workspaceId,String accountId) { return membership(workspaceId,accountId,true); }
    private WorkspaceMember membership(String workspaceId,String accountId,boolean archived) {
        requireEnabledAccount(accountId);
        if (workspaceId == null || workspaceId.isBlank()) throw forbidden();
        WorkspaceMember member=members.findByWorkspaceIdAndAccountId(workspaceId,accountId).orElseThrow(WorkspaceAccessService::forbidden);
        TeamWorkspace workspace=workspaces.findById(workspaceId).orElseThrow(WorkspaceAccessService::forbidden);
        if (!"ACTIVE".equals(workspace.getStatus()) && !(archived && "ARCHIVED".equals(workspace.getStatus()))) throw forbidden();
        return member;
    }
    public Set<String> capabilities(WorkspaceMember member) { return CapabilityPolicy.effective(member); }
    public Set<String> capabilities(String workspaceId,String accountId) { return capabilities(requireMember(workspaceId,accountId)); }
    public WorkspaceMember requireCapability(String workspaceId,String accountId,String capability) {
        WorkspaceMember member=requireMember(workspaceId,accountId);
        if (!capabilities(member).contains(capability)) throw forbidden(); return member;
    }
    public WorkspaceMember requireCapabilityIncludingArchived(String workspaceId,String accountId,String capability) {
        WorkspaceMember member=requireMemberIncludingArchived(workspaceId,accountId);
        if (!capabilities(member).contains(capability)) throw forbidden(); return member;
    }
    public boolean hasCapability(String workspaceId,String accountId,String capability) {
        try { requireCapability(workspaceId,accountId,capability); return true; } catch (ResponseStatusException ignored) { return false; }
    }
    public WorkspaceMember requireManager(String workspaceId,String accountId) { return requireCapability(workspaceId,accountId,"member.manage"); }
    public boolean isMember(String workspaceId,String accountId) {
        try { requireMember(workspaceId,accountId); return true; } catch (ResponseStatusException ignored) { return false; }
    }
    @Transactional(readOnly=true)
    public List<String> listActiveWorkspaceIds() { return workspaces.findByStatusOrderByCreatedAtAsc("ACTIVE").stream().map(TeamWorkspace::getId).toList(); }
    @Transactional
    public WorkspaceView create(String accountId,String name) { return create(accountId,name,null,null,UUID.randomUUID().toString()); }
    @Transactional
    public WorkspaceView create(String accountId,String name,String description,String iconUrl,String requestId) {
        Account actor=accounts.findLockedById(accountId).filter(Account::isEnabled).orElseThrow(WorkspaceAccessService::forbidden);
        String cleanName=validateName(name), cleanDescription=validateDescription(description), cleanIcon=validateIcon(iconUrl), key=validateRequestId(requestId);
        String hash=requestHash(cleanName,cleanDescription,cleanIcon);
        Optional<TeamWorkspace> existing=workspaces.findByCreatedByAccountIdAndCreateRequestId(accountId,key);
        if (existing.isPresent()) {
            TeamWorkspace previous=existing.get();
            if (!Objects.equals(hash,previous.getCreationRequestHash())) throw conflict("requestId 已用于不同的组织创建请求");
            WorkspaceMember member=requireMemberIncludingArchived(previous.getId(),actor.getId());
            return view(previous,member);
        }
        return createBoundary(accountId,UUID.randomUUID().toString(),cleanName,cleanDescription,cleanIcon,"USER",key,hash);
    }
    @Transactional
    public WorkspaceView createPersonal(String accountId,String name) {
        requireEnabledAccount(accountId);
        return createBoundary(accountId,"personal-"+accountId,validateName(name),null,null,"AUTO_PERSONAL",null,null);
    }
    private WorkspaceView createBoundary(String accountId,String id,String name,String description,String icon,String source,String key,String hash) {
        TeamWorkspace workspace=new TeamWorkspace(); workspace.setId(id); workspace.setName(name); workspace.setDescription(description); workspace.setIconUrl(icon);
        workspace.setCreatedByAccountId(accountId); workspace.setCreationSource(source); workspace.setCreateRequestId(key); workspace.setCreationRequestHash(hash);
        workspace=workspaces.saveAndFlush(workspace); // Board trigger runs in this same transaction.
        WorkspaceMember owner=addMembership(id,accountId,"OWNER",null);
        audit.recordOrganization(id,accountId,"organization.created","ORGANIZATION",id,Map.of("creationSource",source));
        return view(workspace,owner);
    }
    @Transactional
    public WorkspaceView rename(String workspaceId,String actorId,String name) { return update(workspaceId,actorId,Map.of("name",name)); }
    @Transactional
    public WorkspaceView update(String workspaceId,String actorId,Map<String,Object> changes) {
        TeamWorkspace workspace=lockWorkspace(workspaceId);
        WorkspaceMember actor=requireCapability(workspaceId,actorId,"org.manage");
        if (!Set.of("name","description","iconUrl").containsAll(changes.keySet())) throw bad("组织资料只能修改名称、介绍和图标");
        if (changes.containsKey("name")) workspace.setName(validateName(string(changes.get("name"))));
        if (changes.containsKey("description")) workspace.setDescription(validateDescription(string(changes.get("description"))));
        if (changes.containsKey("iconUrl")) workspace.setIconUrl(validateIcon(string(changes.get("iconUrl"))));
        workspace=workspaces.save(workspace);
        audit.recordOrganization(workspaceId,actorId,"organization.updated","ORGANIZATION",workspaceId,Map.of("fields",changes.keySet()));
        return view(workspace,actor);
    }
    @Transactional
    public void archive(String workspaceId,String actorId) {
        TeamWorkspace workspace=lockWorkspace(workspaceId); requireOwner(requireMemberIncludingArchived(workspaceId,actorId));
        if ("ARCHIVED".equals(workspace.getStatus())) return;
        workspace.setStatus("ARCHIVED"); workspace.setArchivedAt(LocalDateTime.now()); workspace.setArchivedBy(actorId); workspaces.save(workspace);
        audit.recordOrganization(workspaceId,actorId,"organization.archived","ORGANIZATION",workspaceId,Map.of());
    }
    @Transactional
    public WorkspaceView restore(String workspaceId,String actorId) {
        TeamWorkspace workspace=lockWorkspace(workspaceId); WorkspaceMember actor=requireMemberIncludingArchived(workspaceId,actorId); requireOwner(actor);
        if ("ARCHIVED".equals(workspace.getStatus())) {
            workspace.setStatus("ACTIVE"); workspace.setArchivedAt(null); workspace.setArchivedBy(null); workspaces.save(workspace);
            audit.recordOrganization(workspaceId,actorId,"organization.restored","ORGANIZATION",workspaceId,Map.of());
        }
        return view(workspace,actor);
    }
    @Transactional(readOnly=true)
    public List<MemberView> listMembers(String workspaceId,String actorId) {
        requireMember(workspaceId,actorId);
        return members.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId).stream().map(m -> memberView(m,accounts.findById(m.getAccountId()).orElseThrow(),actorId)).toList();
    }
    /** Membership must only be created after the addressed account accepts its invitation. */
    @Deprecated
    public MemberView addMember(String workspaceId,String actorId,String username,String role) {
        validateInvitationGrant(workspaceId,actorId,validateRole(role),null);
        throw new ResponseStatusException(HttpStatus.GONE,"请创建成员邀请，成员接受后才会加入组织");
    }
    public WorkspaceMember validateInvitationGrant(String workspaceId,String actorId,String role,Collection<String> grants) {
        WorkspaceMember actor=requireManager(workspaceId,actorId);
        CapabilityPolicy.validate(role,grants);
        if (!Set.of("MEMBER","READER").contains(role) || grants != null && !CapabilityPolicy.defaults(role).equals(new HashSet<>(grants))) requireOwner(actor);
        return actor;
    }
    @Transactional
    public MemberView changeRole(String workspaceId,String actorId,String targetId,String role) { return changeRole(workspaceId,actorId,targetId,role,null); }
    @Transactional
    public MemberView changeRole(String workspaceId,String actorId,String targetId,String role,Collection<String> grants) {
        lockWorkspace(workspaceId); requireOwner(requireManager(workspaceId,actorId));
        WorkspaceMember target=members.findByWorkspaceIdAndAccountId(workspaceId,targetId).orElseThrow(WorkspaceAccessService::forbidden);
        String desiredRole=validateRole(role);
        String encoded=grants == null && desiredRole.equals(target.getRole()) ? target.getCapabilitiesJson() : CapabilityPolicy.encode(desiredRole,grants);
        CapabilityPolicy.validate(desiredRole,grants);
        if ("OWNER".equals(target.getRole()) && !"OWNER".equals(desiredRole)) ensureAnotherOwner(workspaceId,targetId);
        if ("OWNER".equals(desiredRole)) requireEnabledAccount(targetId);
        target.setRole(desiredRole); target.setCapabilitiesJson(encoded); target=members.save(target);
        audit.recordOrganization(workspaceId,actorId,"member.permissions.changed","ACCOUNT",targetId,Map.of("role",desiredRole,"capabilities",capabilities(target)));
        return memberView(target,accounts.findById(targetId).orElseThrow(),actorId);
    }
    @Transactional
    public void removeMember(String workspaceId,String actorId,String targetId) {
        lockWorkspace(workspaceId); WorkspaceMember actor=requireMember(workspaceId,actorId);
        WorkspaceMember target=members.findByWorkspaceIdAndAccountId(workspaceId,targetId).orElseThrow(WorkspaceAccessService::forbidden);
        if (!actorId.equals(targetId)) { requireManager(workspaceId,actorId); if (!Set.of("MEMBER","READER").contains(target.getRole())) requireOwner(actor); }
        if ("OWNER".equals(target.getRole())) ensureAnotherOwner(workspaceId,targetId);
        Long count=jdbc.queryForObject("select count(*) from nodes where workspace_id = ? and owner_account_id = ?",Long.class,workspaceId,targetId);
        if (count != null && count > 0) throw conflict("请先移交该成员负责的节点，再移除成员");
        members.delete(target);
        audit.recordOrganization(workspaceId,actorId,"member.removed","ACCOUNT",targetId,Map.of());
    }
    @Transactional
    public void assertCanDeactivate(String accountId) {
        List<WorkspaceMember> owned=members.findByAccountIdOrderByCreatedAtAsc(accountId).stream().filter(m -> "OWNER".equals(m.getRole())).sorted(Comparator.comparing(WorkspaceMember::getWorkspaceId)).toList();
        for (WorkspaceMember member:owned) if ("ACTIVE".equals(lockWorkspace(member.getWorkspaceId()).getStatus())) ensureAnotherOwner(member.getWorkspaceId(),accountId);
    }
    @Transactional
    public WorkspaceView claimLegacy(String administratorId,String ownerAccountId,String name) {
        requirePlatformAdmin(administratorId); requireEnabledAccount(ownerAccountId); TeamWorkspace legacy=lockWorkspace("legacy-unassigned");
        if (!"QUARANTINED".equals(legacy.getStatus()) || !members.findByWorkspaceIdOrderByCreatedAtAsc(legacy.getId()).isEmpty()) throw conflict("历史空间已被认领");
        legacy.setName(validateName(name)); WorkspaceMember owner=addMembership(legacy.getId(),ownerAccountId,"OWNER",null); legacy.setStatus("ACTIVE");
        legacy=workspaces.save(legacy);
        audit.recordOrganization(legacy.getId(),administratorId,"organization.legacy.claimed","ACCOUNT",ownerAccountId,Map.of());
        return view(legacy,owner);
    }
    public Account requirePlatformAdmin(String accountId) {
        Account account=requireEnabledAccount(accountId); if (!"ADMIN".equals(account.getRole())) throw forbidden(); return account;
    }
    Account requireEnabledAccount(String accountId) {
        if (accountId == null) throw forbidden(); return accounts.findById(accountId).filter(Account::isEnabled).orElseThrow(WorkspaceAccessService::forbidden);
    }
    TeamWorkspace lockWorkspace(String id) { return workspaces.findLockedById(id).orElseThrow(WorkspaceAccessService::forbidden); }
    private void ensureAnotherOwner(String workspaceId,String exceptId) {
        boolean another=members.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId).stream().anyMatch(m -> "OWNER".equals(m.getRole()) && !exceptId.equals(m.getAccountId()) && accounts.findById(m.getAccountId()).filter(Account::isEnabled).isPresent());
        if (!another) throw conflict("组织必须保留至少一位启用的所有者，请先转交所有权；停用账户前也可先归档组织");
    }
    WorkspaceMember addMembership(String workspaceId,String accountId,String role,String grantsJson) {
        WorkspaceMember member=new WorkspaceMember(); member.setId(UUID.randomUUID().toString()); member.setWorkspaceId(workspaceId); member.setAccountId(accountId); member.setRole(role); member.setCapabilitiesJson(grantsJson); return members.save(member);
    }
    static void requireOwner(WorkspaceMember member) { if (!"OWNER".equals(member.getRole())) throw forbidden(); }
    static String validateRole(String value) {
        String role=value == null || value.isBlank() ? "MEMBER" : value.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("OWNER","ADMIN","MEMBER","READER").contains(role)) throw bad("无效的组织角色"); return role;
    }
    static String validateRequestId(String key) {
        if (key == null || !key.matches("[A-Za-z0-9_.:-]{8,100}")) throw bad("请提供 8–100 位 requestId 以安全重试创建请求"); return key;
    }
    private static String validateName(String value) {
        if (value == null || value.isBlank() || value.trim().length()>100) throw bad("组织名称需为 1–100 个字符"); return value.trim();
    }
    private static String validateDescription(String value) {
        if (value == null || value.isBlank()) return null; if (value.length()>2000) throw bad("组织介绍最多 2000 个字符"); return value.trim();
    }
    private static String validateIcon(String value) {
        if (value == null || value.isBlank()) return null;
        try { URI uri=URI.create(value.trim()); if (value.length()>1000 || !"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null) throw new IllegalArgumentException(); return uri.toASCIIString(); }
        catch (IllegalArgumentException e) { throw bad("图标需为不含凭据或查询参数的 HTTPS 图片地址"); }
    }
    private static String requestHash(String... values) {
        try { MessageDigest hash=MessageDigest.getInstance("SHA-256"); for (String value:values) { byte[] bytes=(value==null?"":value).getBytes(StandardCharsets.UTF_8); hash.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII)); hash.update((byte)':'); hash.update(bytes); } return HexFormat.of().formatHex(hash.digest()); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private WorkspaceView view(TeamWorkspace w,WorkspaceMember m) {
        return new WorkspaceView(w.getId(),w.getName(),w.getStatus(),m.getRole(),w.getCreatedAt(),w.getMaxConcurrentTasks(),w.getStorageLimitBytes(),w.getModelTokenLimit(),w.getCreatedByAccountId(),w.getCreationSource(),w.getDescription(),w.getIconUrl(),w.getId(),capabilities(m),members.findByWorkspaceIdOrderByCreatedAtAsc(w.getId()).stream().filter(member -> accounts.findById(member.getAccountId()).filter(Account::isEnabled).isPresent()).count());
    }
    private MemberView memberView(WorkspaceMember m,Account a,String actorId) { return new MemberView(a.getId(),a.getId(),a.getName(),a.getUsername(),a.getId().equals(actorId)?a.getEmail():null,m.getRole(),a.isEnabled(),m.getCreatedAt(),capabilities(m)); }
    private static String string(Object value) { return value == null ? null : String.valueOf(value); }
    static ResponseStatusException forbidden() { return new ResponseStatusException(HttpStatus.FORBIDDEN,"无权访问该组织或执行此操作"); }
    static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
}
