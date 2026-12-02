package com.ainodes.modules.personal.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.ainodes.modules.personal.application.PersonalSupport.*;

@Service
public class PersonalPageService {
    private final JdbcTemplate jdbc;private final PersonalSupport auth;private final PersonalContentPolicy policy;private final PersonalAssetService assets;
    public PersonalPageService(JdbcTemplate jdbc,PersonalSupport auth,PersonalContentPolicy policy,PersonalAssetService assets) {this.jdbc=jdbc;this.auth=auth;this.policy=policy;this.assets=assets;}
    @Transactional(readOnly=true)
    public List<Map<String,Object>> list(String actor) {auth.account(actor,false);return jdbc.queryForList("select * from personal_pages where owner_account_id=? and status<>'DELETED' order by updated_at desc",actor).stream().map(r->view(r,false)).toList();}
    @Transactional
    public Map<String,Object> create(String actor,Map<String,Object> body) {
        auth.account(actor,true);String requestId=text(body.get("requestId"),100,true);
        var prior=jdbc.queryForList("select * from personal_pages where owner_account_id=? and request_id=?",actor,requestId);
        if(!prior.isEmpty()) {if("DELETED".equals(prior.get(0).get("status")))throw error(410,"此请求创建的页面已删除");return view(prior.get(0),true);}
        if(auth.count("select count(*) from personal_pages where owner_account_id=?",actor)>=200)throw error(409,"每个账户最多创建 200 个页面");
        String slug=text(body.get("slug"),80,true);
        if(!slug.matches("[a-z0-9][a-z0-9-]{2,79}"))throw error(400,"访问标识需为 3–80 位小写字母、数字或短横线");
        String id=UUID.randomUUID().toString();jdbc.update("insert into personal_pages(id,owner_account_id,request_id,slug,title) values(?,?,?,?,?)",id,actor,requestId,slug,text(body.get("title"),120,true));
        return view(owned(actor,id,false),true);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> get(String actor,String id) {auth.account(actor,false);return view(owned(actor,id,false),true);}
    @Transactional
    public Map<String,Object> update(String actor,String id,Map<String,Object> body) {
        auth.account(actor,false);var page=owned(actor,id,true);match(page,version(body.get("ifMatch")));
        if("ARCHIVED".equals(page.get("status")))throw error(409,"请先恢复归档页面");
        var blocks=policy.validate(body.get("blocks"),actor);
        jdbc.update("update personal_pages set title=?,visibility=?,draft_json=?,version=version+1,updated_at=CURRENT_TIMESTAMP where id=? and owner_account_id=?",text(body.get("title"),120,true),visibility(body.get("visibility")),policy.write(blocks),id,actor);
        return view(owned(actor,id,false),true);
    }
    @Transactional
    public Map<String,Object> transition(String actor,String id,String action,long expected) {
        auth.account(actor,false);var page=owned(actor,id,true);match(page,expected);
        String status=page.get("status").toString();long next=expected+1;
        switch(action) {
            case "publish"->{
                if(status.equals("ARCHIVED"))throw error(409,"请先恢复页面，再显式发布");
                var blocks=policy.validate(policy.read(page.get("draft_json").toString()),actor);
                jdbc.update("insert into personal_page_snapshots(page_id,owner_account_id,version,title,visibility,content_json) values(?,?,?,?,?,?)",id,actor,next,page.get("title"),page.get("visibility"),policy.write(blocks));
                Set<String> bound=new HashSet<>();for(var b:blocks)if(b.containsKey("assetId"))bound.add(b.get("assetId").toString());
                for(String asset:bound)jdbc.update("insert into personal_page_snapshot_assets(page_id,version,owner_account_id,asset_id) values(?,?,?,?)",id,next,actor,asset);
                jdbc.update("update personal_pages set published_version=?,status='PUBLISHED',version=?,updated_at=CURRENT_TIMESTAMP where id=? and owner_account_id=?",next,next,id,actor);
            }
            case "withdraw"->{if(!status.equals("PUBLISHED"))throw error(409,"此页面尚未发布");setState(actor,id,"DRAFT",next);}
            case "archive"->{if(status.equals("ARCHIVED"))throw error(409,"页面已归档");setState(actor,id,"ARCHIVED",next);}
            case "restore"->{if(!status.equals("ARCHIVED"))throw error(409,"仅归档页面可以恢复");setState(actor,id,"DRAFT",next);}
            case "delete"->{setState(actor,id,"DELETED",next);return Map.of("id",id,"status","DELETED","version",next);}
            default->throw error(400,"无效的页面操作");
        }
        return view(owned(actor,id,false),true);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> published(String slug,String actor) {
        var row=publishedRow(slug,actor);var result=new LinkedHashMap<String,Object>();result.put("slug",slug);result.put("title",row.get("snapshot_title"));result.put("blocks",policy.read(row.get("content_json").toString()));result.put("publishedVersion",row.get("published_version"));result.put("publishedAt",row.get("published_at"));return result;
    }
    @Transactional(readOnly=true)
    public PersonalAssetService.Asset publishedAsset(String slug,String actor,String assetId) {
        var page=publishedRow(slug,actor);
        if(auth.count("select count(*) from personal_page_snapshot_assets where page_id=? and version=? and asset_id=?",page.get("id"),page.get("published_version"),assetId)!=1)throw error(404,"图片不存在");
        return assets.read(assetId,page.get("owner_account_id").toString());
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> visiblePages(String target,String actor) {
        auth.account(actor,false);auth.account(target,false);
        if(auth.blocked(actor,target))throw error(404,"用户不可访问");
        return jdbc.queryForList("select p.slug,s.title,s.visibility from personal_pages p join personal_page_snapshots s on s.page_id=p.id and s.version=p.published_version where p.owner_account_id=? and p.status='PUBLISHED' order by s.published_at desc",target)
            .stream().filter(r->auth.visible(target,actor,r.get("visibility").toString())).map(r->Map.<String,Object>of("title",r.get("title"),"slug",r.get("slug"))).toList();
    }
    private Map<String,Object> publishedRow(String slug,String actor) {
        if(actor!=null)auth.account(actor,false);
        var rows=jdbc.queryForList("select p.id,p.owner_account_id,p.published_version,s.title as snapshot_title,s.visibility as snapshot_visibility,s.content_json,s.published_at from personal_pages p join personal_page_snapshots s on s.page_id=p.id and s.version=p.published_version join accounts a on a.id=p.owner_account_id where p.slug=? and p.status='PUBLISHED' and a.enabled=true",slug);
        if(rows.isEmpty())throw error(404,"页面不存在或未向你开放");var page=rows.get(0);
        if(!auth.visible(page.get("owner_account_id").toString(),actor,page.get("snapshot_visibility").toString()))throw error(404,"页面不存在或未向你开放");return page;
    }
    private Map<String,Object> owned(String actor,String id,boolean lock) {return jdbc.queryForList("select * from personal_pages where id=? and owner_account_id=? and status<>'DELETED'"+(lock?" for update":""),id,actor).stream().findFirst().orElseThrow(()->error(404,"页面不存在"));}
    private void setState(String actor,String id,String status,long version) {jdbc.update("update personal_pages set status=?,published_version=null,version=?,updated_at=CURRENT_TIMESTAMP where id=? and owner_account_id=?",status,version,id,actor);}
    private Map<String,Object> view(Map<String,Object> row,boolean content) {
        var r=new LinkedHashMap<String,Object>();for(String field:List.of("id","slug","title","visibility","status","version"))r.put(field,row.get(field));
        r.put("publishedVersion",row.get("published_version"));r.put("createdAt",row.get("created_at"));r.put("updatedAt",row.get("updated_at"));
        r.put("url","/p/"+row.get("slug"));if(content)r.put("blocks",policy.read(row.get("draft_json").toString()));return r;
    }
}
