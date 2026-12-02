package com.ainodes.modules.personal.application;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Component
public class PersonalSupport {
    private final JdbcTemplate jdbc;
    public PersonalSupport(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public Map<String,Object> account(String id, boolean lock) {
        if(id==null) throw error(401,"请先登录");
        return jdbc.queryForList("select id,name,username,email from accounts where id=? and enabled=true"+(lock?" for update":""),id)
            .stream().findFirst().orElseThrow(()->error(404,"账户不可用"));
    }
    public void lockPair(String actor,String target) {
        if(Objects.equals(actor,target)) throw error(400,"不能对自己执行此操作");
        List<String> ids=new ArrayList<>(List.of(actor,target)); Collections.sort(ids);
        for(String id:ids) account(id,true);
    }
    public boolean blocked(String first,String second) {
        if(first==null||second==null||first.equals(second)) return false;
        return count("select count(*) from personal_blocks where (actor_id=? and target_id=?) or (actor_id=? and target_id=?)",first,second,second,first)>0;
    }
    public boolean friends(String first,String second) {
        if(first==null||second==null||first.equals(second)||blocked(first,second)) return false;
        String low=first.compareTo(second)<0?first:second, high=first.compareTo(second)<0?second:first;
        return count("select count(*) from personal_friendships where account_low=? and account_high=?",low,high)>0;
    }
    public boolean visible(String owner,String actor,String visibility) {
        if(Objects.equals(owner,actor)) return true;
        if(blocked(owner,actor)) return false;
        return "PUBLIC".equals(visibility)||("FRIENDS".equals(visibility)&&friends(owner,actor));
    }
    public void assetOwned(String id,String owner) {
        if(id==null||count("select count(*) from personal_assets where id=? and owner_account_id=?",id,owner)!=1)
            throw error(400,"图片不存在或不属于本人");
    }
    public long count(String sql,Object...args) { Long value=jdbc.queryForObject(sql,Long.class,args); return value==null?0:value; }
    public static String text(Object input,int max,boolean required) {
        if(input!=null&&!(input instanceof String)) throw error(400,"文本字段格式不正确");
        String value=input==null?"":((String)input).strip();
        if(value.length()>max||(required&&value.isBlank())||value.chars().anyMatch(c->(c<32&&c!='\n'&&c!='\r'&&c!='\t')||c==127))
            throw error(400,"文本为空、过长或含无效控制字符");
        return value;
    }
    public static String visibility(Object value) {
        String v=text(value,16,true);
        if(!Set.of("SELF","FRIENDS","PUBLIC").contains(v)) throw error(400,"无效的可见范围");
        return v;
    }
    public static long version(Object raw) {
        if(!(raw instanceof Number n)||n.doubleValue()!=n.longValue()||n.longValue()<0) throw error(428,"请提供 ifMatch 版本");
        return n.longValue();
    }
    public static void match(Map<String,Object> row,long expected) {
        if(((Number)row.get("version")).longValue()!=expected) throw error(409,"内容已在其他窗口修改，请重新加载后再保存");
    }
    public static ResponseStatusException error(int code,String message) { return new ResponseStatusException(HttpStatus.valueOf(code),message); }
}
