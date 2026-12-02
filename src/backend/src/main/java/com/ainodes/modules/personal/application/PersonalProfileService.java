package com.ainodes.modules.personal.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.ainodes.modules.personal.application.PersonalSupport.*;

@Service
public class PersonalProfileService {
    private final JdbcTemplate jdbc; private final PersonalSupport auth;private final PersonalAssetService assets;
    public PersonalProfileService(JdbcTemplate jdbc,PersonalSupport auth,PersonalAssetService assets) {this.jdbc=jdbc;this.auth=auth;this.assets=assets;}
    @Transactional(readOnly=true)
    public Map<String,Object> get(String actor,String target) {
        auth.account(actor,false);var account=auth.account(target,false);var profile=profile(target);
        boolean own=actor.equals(target);
        if(!own&&!auth.visible(target,actor,profile.get("profile_visibility").toString())) throw error(404,"该资料未向你开放");
        Map<String,Object> view=new LinkedHashMap<>();view.put("id",target);view.put("name",account.get("name"));view.put("username",account.get("username"));
        view.put("bio",profile.get("bio"));view.put("avatarUrl",profile.get("avatar_asset_id")==null?null:(own?"/api/personal/assets/"+profile.get("avatar_asset_id"):"/api/personal/users/"+target+"/avatar"));
        if(auth.visible(target,actor,profile.get("contact_visibility").toString())) {view.put("contact",profile.get("contact"));view.put("email",account.get("email"));}
        if(own) {view.put("avatarAssetId",profile.get("avatar_asset_id"));view.put("contactVisibility",profile.get("contact_visibility"));view.put("profileVisibility",profile.get("profile_visibility"));view.put("version",profile.get("version"));}
        else view.put("isFriend",auth.friends(actor,target));
        return view;
    }
    @Transactional
    public Map<String,Object> update(String actor,Map<String,Object> body) {
        auth.account(actor,true);
        jdbc.update("insert into personal_profiles(account_id) values(?) on conflict do nothing",actor);
        var current=profile(actor);match(current,version(body.get("ifMatch")));
        String name=text(body.get("name"),80,true),email=text(body.get("email"),254,false);
        if(!email.isEmpty()&&!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) throw error(400,"邮箱格式不正确");
        String bio=text(body.get("bio"),2000,false),contact=text(body.get("contact"),500,false);
        String avatar=text(body.get("avatarAssetId"),100,false);if(!avatar.isEmpty()) auth.assetOwned(avatar,actor);
        jdbc.update("update accounts set name=?,email=? where id=?",name,email.isEmpty()?null:email,actor);
        jdbc.update("update personal_profiles set bio=?,contact=?,avatar_asset_id=?,profile_visibility=?,contact_visibility=?,version=version+1 where account_id=?",bio,contact,avatar.isEmpty()?null:avatar,visibility(body.get("profileVisibility")),visibility(body.get("contactVisibility")),actor);
        return get(actor,actor);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> search(String actor,String username) {
        auth.account(actor,false);String exact=text(username,32,true).toLowerCase(Locale.ROOT);
        if(!exact.matches("[a-z0-9_.-]{3,32}")) throw error(400,"请输入完整用户名，至少 3 个字符");
        return jdbc.queryForList("select id,name,username from accounts where lower(username)=? and enabled=true and id<>?",exact,actor)
            .stream().filter(a->!auth.blocked(actor,a.get("id").toString())).toList(); // Search exposes no bio, avatar, contact or organization information.
    }
    @Transactional(readOnly=true)
    public PersonalAssetService.Asset avatar(String actor,String target) {
        get(actor,target);String id=(String)profile(target).get("avatar_asset_id");
        if(id==null) throw error(404,"未设置头像");return assets.read(id,target);
    }
    Map<String,Object> profile(String id) {
        var rows=jdbc.queryForList("select * from personal_profiles where account_id=?",id);
        if(!rows.isEmpty())return rows.get(0);
        var row=new HashMap<String,Object>();row.put("bio","");row.put("contact","");row.put("avatar_asset_id",null);row.put("profile_visibility","SELF");row.put("contact_visibility","SELF");row.put("version",0L);return row;
    }
}
