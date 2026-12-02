package com.ainodes.modules.personal.application;

import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.ainodes.modules.collaboration.application.MessageBrowseService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Service
public class PersonalHomeService {
    private final JdbcTemplate jdbc;private final PersonalSupport auth;private final PersonalProfileService profiles;private final FriendService friends;
    private final WorkspaceAccessService spaces;private final TransactionTemplate scopeTx;
    private final MessageBrowseService messages;
    private record ScopedTodos(List<Map<String,Object>> items,boolean truncated) {}
    private static final Comparator<Map<String,Object>> TODO_ORDER=Comparator.comparing((Map<String,Object> r)->Objects.toString(r.get("createdAt"),"1970-01-01T00:00:00").replace(' ','T')).thenComparing(r->Objects.toString(r.get("id"),""));
    public PersonalHomeService(JdbcTemplate jdbc,PersonalSupport auth,PersonalProfileService profiles,FriendService friends,WorkspaceAccessService spaces,PlatformTransactionManager transactions,MessageBrowseService messages) {
        this.jdbc=jdbc;this.auth=auth;this.profiles=profiles;this.friends=friends;this.spaces=spaces;
        this.messages=messages;
        scopeTx=new TransactionTemplate(transactions);scopeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);scopeTx.setReadOnly(true);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> home(String actor) {
        auth.account(actor,false);
        var organizations=jdbc.queryForList("select w.id,w.id as \"boardId\",w.name,w.status,w.description,w.created_by_account_id as \"createdByAccountId\",w.creation_source as \"creationSource\",m.role,(select count(*) from workspace_members x join accounts a on a.id=x.account_id where x.workspace_id=w.id and a.enabled=true) as \"memberCount\",w.created_at as \"createdAt\" from workspace_members m join team_workspaces w on w.id=m.workspace_id where m.account_id=? and w.status in ('ACTIVE','ARCHIVED') order by w.created_at desc",actor);
        Map<String,Object> stats=new LinkedHashMap<>();
        stats.put("createdOrganizations",auth.count("select count(*) from team_workspaces where created_by_account_id=? and creation_source='USER' and status in ('ACTIVE','ARCHIVED')",actor));
        stats.put("joinedOrganizations",organizations.stream().filter(w->"ACTIVE".equals(w.get("status"))).count());
        stats.put("managedOrganizations",organizations.stream().filter(w->"ACTIVE".equals(w.get("status"))&&Set.of("OWNER","ADMIN").contains(w.get("role"))).count());
        stats.put("pages",auth.count("select count(*) from personal_pages where owner_account_id=? and status<>'DELETED'",actor));
        for(String status:List.of("DRAFT","PUBLISHED","ARCHIVED"))stats.put(switch(status){case "DRAFT"->"draftPages";case "PUBLISHED"->"publishedPages";default->"archivedPages";},auth.count("select count(*) from personal_pages where owner_account_id=? and status=?",actor,status));
        stats.put("friends",friends.friends(actor).size());
        stats.put("pendingFriendRequests",auth.count("select count(*) from personal_friend_requests where recipient_id=? and status='PENDING' and expires_at>CURRENT_TIMESTAMP",actor));
        stats.put("pendingOrganizationInvitations",auth.count("select count(*) from workspace_invitations where target_account_id=? and status='PENDING' and expires_at>CURRENT_TIMESTAMP",actor));
        return Map.of("profile",profiles.get(actor,actor),"statistics",stats,"organizations",organizations);
    }
    /** No encompassing transaction: finish identity lookup before acquiring each isolated organization connection. */
    public Map<String,Object> todos(String actor) {
        auth.account(actor,false);var memberships=spaces.listForAccount(actor);
        List<Map<String,Object>> result=new ArrayList<>();List<String> unavailable=new ArrayList<>();boolean truncated=false;
        for(var space:memberships) {
            try(var ignored=WorkspaceContext.open(space.id(),actor)) {
                var rows=scopeTx.execute(status->{
                    spaces.requireMember(space.id(),actor);List<Map<String,Object>> scoped=new ArrayList<>();boolean more=false;
                    scoped.addAll(jdbc.queryForList("select id,'HUMAN_REQUEST' as kind,title,status,target_human_node_id as \"nodeId\",created_at as \"createdAt\" from human_requests where assignee_account_id=? and status in ('OPEN','PARTIAL') order by created_at asc limit 201",actor));
                    if(spaces.hasCapability(space.id(),actor,"publication.approve")) {
                        scoped.addAll(jdbc.queryForList("select id,'PUBLICATION_REVIEW' as kind,title,status,integration_node_id as \"nodeId\",created_at as \"createdAt\" from publication_drafts where status in ('PENDING_REVIEW','NEEDS_RECONCILIATION') order by created_at asc limit 201"));
                        scoped.addAll(jdbc.queryForList("select id,'REPLY_REVIEW' as kind,'评论回复待审核' as title,status,integration_node_id as \"nodeId\",created_at as \"createdAt\" from xiaohongshu_reply_drafts where status in ('PENDING_REVIEW','NEEDS_RECONCILIATION') order by created_at asc limit 201"));
                    }
                    if(spaces.hasCapability(space.id(),actor,"task.run")) {
                        var page=messages.approvals(100,null,"");more=page.hasMore();
                        for(var message:page.items()) {
                            var row=new LinkedHashMap<String,Object>();row.put("id",message.getId());row.put("kind","MESSAGE_APPROVAL");
                            String title=Objects.toString(message.getSummary(),"").isBlank()?Objects.toString(message.getContent(),"待审批请求"):message.getSummary();
                            row.put("title",title.length()>160?title.substring(0,160)+"…":title);
                            row.put("status","PENDING_REVIEW");row.put("nodeId",message.getToNodeId());row.put("createdAt",message.getCreatedAt());scoped.add(row);
                        }
                    }
                    for(var row:scoped){row.put("workspaceId",space.id());row.put("workspaceName",space.name());}
                    scoped.sort(TODO_ORDER);
                    return new ScopedTodos(scoped,more||scoped.size()>200);
                });
                if(rows!=null){truncated|=rows.truncated();result.addAll(rows.items().stream().limit(200).toList());}
            } catch(ResponseStatusException e) {unavailable.add(space.id());} // A concurrent membership removal cannot expose a former space.
        }
        result.sort(TODO_ORDER);
        return Map.of("items",result,"unavailableOrganizations",unavailable,"truncated",truncated);
    }
}
