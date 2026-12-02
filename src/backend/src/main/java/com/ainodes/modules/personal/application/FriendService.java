package com.ainodes.modules.personal.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.ainodes.modules.personal.application.PersonalSupport.*;

@Service
public class FriendService {
    private final JdbcTemplate jdbc; private final PersonalSupport auth;
    public FriendService(JdbcTemplate jdbc,PersonalSupport auth) { this.jdbc=jdbc;this.auth=auth; }
    @Transactional
    public Map<String,Object> send(String actor,String target) {
        auth.lockPair(actor,target);
        if(auth.blocked(actor,target)) throw error(404,"无法向该用户发送请求");
        if(auth.friends(actor,target)) throw error(409,"已经是好友");
        expire();
        String low=actor.compareTo(target)<0?actor:target, high=actor.compareTo(target)<0?target:actor;
        var existing=jdbc.queryForList("select * from personal_friend_requests where pair_low=? and pair_high=? and status='PENDING'",low,high);
        if(!existing.isEmpty()) {
            if(actor.equals(existing.get(0).get("sender_id"))) return requestView(existing.get(0),actor);
            throw error(409,"对方已向你发送请求，请在收件箱接受");
        }
        if(auth.count("select count(*) from personal_friend_requests where sender_id=? and created_at>CURRENT_TIMESTAMP-INTERVAL '1' HOUR",actor)>=20)
            throw error(429,"每小时最多发送 20 次好友请求，请稍后再试");
        if(auth.count("select count(*) from personal_friend_requests where pair_low=? and pair_high=? and created_at>CURRENT_TIMESTAMP-INTERVAL '1' DAY",low,high)>0)
            throw error(429,"同一用户 24 小时内只能收到一次好友请求");
        String id=UUID.randomUUID().toString();
        jdbc.update("insert into personal_friend_requests(id,sender_id,recipient_id,pair_low,pair_high,expires_at) values(?,?,?,?,?,CURRENT_TIMESTAMP+INTERVAL '7' DAY)",id,actor,target,low,high);
        notify(target,"FRIEND_REQUEST",id,"你收到了一条好友请求");
        return requestView(row(id),actor);
    }
    @Transactional
    public Map<String,Object> act(String actor,String id,String action) {
        var initial=row(id); String sender=initial.get("sender_id").toString(), recipient=initial.get("recipient_id").toString();
        if(!actor.equals(sender)&&!actor.equals(recipient)) throw error(404,"请求不存在");
        auth.lockPair(sender,recipient); expire(); var row=row(id);
        String desired=switch(action) {case "accept"->"ACCEPTED";case "decline"->"DECLINED";case "revoke"->"REVOKED";default->throw error(400,"无效操作");};
        if((action.equals("revoke")&&!actor.equals(sender))||(!action.equals("revoke")&&!actor.equals(recipient))) throw error(403,"不能处理他人的请求");
        if(auth.blocked(sender,recipient)) throw error(404,"请求不可用");
        if(desired.equals(row.get("status"))) return requestView(row,actor); // Never recreate a removed friendship on acceptance replay.
        if(!"PENDING".equals(row.get("status"))) throw error(409,"请求已处理或已过期");
        jdbc.update("update personal_friend_requests set status=?,updated_at=CURRENT_TIMESTAMP where id=?",desired,id);
        if(desired.equals("ACCEPTED")) jdbc.update("insert into personal_friendships(account_low,account_high) values(?,?) on conflict do nothing",row.get("pair_low"),row.get("pair_high"));
        notify(actor.equals(sender)?recipient:sender,"FRIEND_"+desired,id,switch(desired){case "ACCEPTED"->"好友请求已接受";case "DECLINED"->"好友请求已拒绝";default->"好友请求已撤销";});
        return requestView(row(id),actor);
    }
    @Transactional
    public List<Map<String,Object>> requests(String actor) {
        auth.account(actor,false); expire();
        return jdbc.queryForList("select * from personal_friend_requests where sender_id=? or recipient_id=? order by created_at desc limit 100",actor,actor).stream()
            .filter(r->!auth.blocked(actor,actor.equals(r.get("sender_id"))?r.get("recipient_id").toString():r.get("sender_id").toString())).map(r->requestView(r,actor)).toList();
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> friends(String actor) {
        auth.account(actor,false);
        return jdbc.queryForList("select a.id,a.name,a.username from personal_friendships f join accounts a on a.id=case when f.account_low=? then f.account_high else f.account_low end where (f.account_low=? or f.account_high=?) and a.enabled=true order by a.name",actor,actor,actor)
            .stream().filter(a->!auth.blocked(actor,a.get("id").toString())).toList();
    }
    @Transactional
    public void remove(String actor,String target) { auth.lockPair(actor,target); deleteFriend(actor,target); }
    @Transactional
    public void block(String actor,String target) {
        auth.lockPair(actor,target);
        jdbc.update("insert into personal_blocks(actor_id,target_id) values(?,?) on conflict do nothing",actor,target);
        deleteFriend(actor,target);
        jdbc.update("update personal_friend_requests set status='REVOKED',updated_at=CURRENT_TIMESTAMP where status='PENDING' and ((sender_id=? and recipient_id=?) or (sender_id=? and recipient_id=?))",actor,target,target,actor);
    }
    @Transactional
    public void unblock(String actor,String target) { auth.account(actor,true);jdbc.update("delete from personal_blocks where actor_id=? and target_id=?",actor,target); }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> blocks(String actor) {
        auth.account(actor,false);return jdbc.queryForList("select a.id,a.name,a.username from personal_blocks b join accounts a on a.id=b.target_id where b.actor_id=? order by b.created_at desc",actor);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> notifications(String actor) {
        auth.account(actor,false);
        return jdbc.queryForList("select id,type,resource_id as \"resourceId\",text,read_at as \"readAt\",created_at as \"createdAt\" from personal_notifications where account_id=? order by created_at desc limit 100",actor);
    }
    @Transactional
    public void readNotification(String actor,String id) {
        auth.account(actor,false);
        if(jdbc.update("update personal_notifications set read_at=coalesce(read_at,CURRENT_TIMESTAMP) where id=? and account_id=?",id,actor)==0) throw error(404,"通知不存在");
    }
    private void deleteFriend(String a,String b) { jdbc.update("delete from personal_friendships where (account_low=? and account_high=?) or (account_low=? and account_high=?)",a,b,b,a); }
    private void expire() { jdbc.update("update personal_friend_requests set status='EXPIRED',updated_at=CURRENT_TIMESTAMP where status='PENDING' and expires_at<=CURRENT_TIMESTAMP"); }
    private Map<String,Object> row(String id) { return jdbc.queryForList("select * from personal_friend_requests where id=?",id).stream().findFirst().orElseThrow(()->error(404,"请求不存在")); }
    private Map<String,Object> requestView(Map<String,Object> row,String actor) {
        String other=actor.equals(row.get("sender_id"))?row.get("recipient_id").toString():row.get("sender_id").toString();
        var accounts=jdbc.queryForList("select id,name,username from accounts where id=?",other);
        var result=new LinkedHashMap<String,Object>();result.put("id",row.get("id"));result.put("direction",actor.equals(row.get("sender_id"))?"OUTGOING":"INCOMING");
        result.put("status",row.get("status"));result.put("user",accounts.isEmpty()?Map.of("id",other,"name","账户不可用"):accounts.get(0));
        result.put("createdAt",row.get("created_at"));result.put("expiresAt",row.get("expires_at"));return result;
    }
    private void notify(String actor,String type,String resource,String text) { jdbc.update("insert into personal_notifications(id,account_id,type,resource_id,text) values(?,?,?,?,?)",UUID.randomUUID().toString(),actor,type,resource,text); }
}
