package com.ainodes.modules.personal.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;
import static com.ainodes.modules.personal.application.PersonalSupport.*;

@Service
public class PersonalNotificationService {
    private final JdbcTemplate jdbc;private final PersonalSupport auth;private final FriendService friends;private final PersonalHomeService home;
    public PersonalNotificationService(JdbcTemplate jdbc,PersonalSupport auth,FriendService friends,PersonalHomeService home){this.jdbc=jdbc;this.auth=auth;this.friends=friends;this.home=home;}
    /** Live task/review notices are rebuilt under current organization permissions, never copied to a public/global payload store. */
    @SuppressWarnings("unchecked")
    public List<Map<String,Object>> list(String actor) {
        auth.account(actor,false);List<Map<String,Object>> notices=new ArrayList<>(friends.notifications(actor));
        var roleChanges=jdbc.queryForList("select id,action,created_at from identity_audit_events where target_type='ACCOUNT' and target_id=? and action in ('member.permissions.changed','member.removed') order by created_at desc limit 50",actor);
        for(var row:roleChanges)notices.add(notice("ROLE:"+row.get("id"),"ORGANIZATION_MEMBERSHIP","member.removed".equals(row.get("action"))?"你的一项组织成员关系已被移除":"你在组织中的角色或权限已变更",row.get("created_at")));
        var invitations=jdbc.queryForList("select i.id,i.created_at from workspace_invitations i join team_workspaces w on w.id=i.workspace_id where i.target_account_id=? and i.status='PENDING' and i.expires_at>CURRENT_TIMESTAMP and w.status='ACTIVE' order by i.created_at desc limit 50",actor);
        for(var row:invitations)notices.add(notice("INVITE:"+row.get("id"),"ORGANIZATION_INVITATION","你收到了一条组织邀请，请在收件箱处理",row.get("created_at")));
        var todos=(List<Map<String,Object>>)home.todos(actor).get("items");
        for(var row:todos.stream().limit(100).toList())notices.add(notice("TODO:"+row.get("kind")+":"+row.get("workspaceId")+":"+row.get("id"),row.get("kind").toString(),row.get("workspaceName")+" · "+row.get("title"),row.get("createdAt")));
        var reads=jdbc.queryForList("select event_id,read_at from personal_notification_reads where account_id=?",actor);
        Map<String,Object> readAt=new HashMap<>();for(var row:reads)readAt.put(row.get("event_id").toString(),row.get("read_at"));
        for(var row:notices)if(readAt.containsKey(row.get("id")))row.put("readAt",readAt.get(row.get("id")));
        notices.sort(Comparator.comparing(r->String.valueOf(r.get("createdAt")),Comparator.reverseOrder()));return notices.stream().limit(200).toList();
    }
    public void read(String actor,String id) {
        if(id==null||id.length()>255||list(actor).stream().noneMatch(r->id.equals(r.get("id"))))throw error(404,"通知不存在或已无访问权限");
        jdbc.update("insert into personal_notification_reads(account_id,event_id) values(?,?) on conflict do nothing",actor,id);
    }
    private Map<String,Object> notice(String id,String type,String text,Object at){var row=new LinkedHashMap<String,Object>();row.put("id",id);row.put("type",type);row.put("text",text);row.put("createdAt",at);row.put("readAt",null);return row;}
}
