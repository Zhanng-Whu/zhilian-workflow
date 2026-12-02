package com.ainodes.modules.personal.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.util.*;
import static com.ainodes.modules.personal.application.PersonalSupport.*;

@Component
public class PersonalContentPolicy {
    private final ObjectMapper json;private final PersonalSupport auth;
    public PersonalContentPolicy(ObjectMapper json,PersonalSupport auth){this.json=json;this.auth=auth;}
    public List<Map<String,Object>> validate(Object raw,String actor) {
        if(!(raw instanceof List<?> input)||input.size()>100) throw error(400,"最多支持 100 个内容块");
        List<Map<String,Object>> out=new ArrayList<>();
        for(Object item:input) {
            if(!(item instanceof Map<?,?> block)) throw error(400,"内容块格式错误");
            String type=text(block.get("type"),20,true);
            Set<String> allowed=switch(type){case "TEXT"->Set.of("type","text");case "IMAGE"->Set.of("type","assetId","alt");case "LINK"->Set.of("type","label","url");case "WORK"->Set.of("type","title","text","url","assetId");default->throw error(400,"仅支持文本、图片、链接和作品卡片");};
            if(!allowed.containsAll(block.keySet())) throw error(400,"内容块包含不受支持的字段");
            Map<String,Object> clean=new LinkedHashMap<>();clean.put("type",type);
            switch(type) {
                case "TEXT"->clean.put("text",text(block.get("text"),10000,true));
                case "IMAGE"->{clean.put("assetId",owned(block.get("assetId"),actor));clean.put("alt",text(block.get("alt"),300,false));}
                case "LINK"->{clean.put("label",text(block.get("label"),120,true));clean.put("url",safeLink(block.get("url")));}
                case "WORK"->{clean.put("title",text(block.get("title"),120,true));clean.put("text",text(block.get("text"),3000,false));
                    if(block.get("url")!=null&&!block.get("url").toString().isBlank())clean.put("url",safeLink(block.get("url")));
                    if(block.get("assetId")!=null&&!block.get("assetId").toString().isBlank())clean.put("assetId",owned(block.get("assetId"),actor));}
                default->throw error(400,"未知内容块");
            }
            out.add(clean);
        }
        if(write(out).length()>50000)throw error(400,"页面内容最多 50000 个字符");return out;
    }
    private String owned(Object value,String actor) {String id=text(value,100,true);auth.assetOwned(id,actor);return id;}
    /** Links are outbound navigations only: no third-party image/embed fetch, query credentials or internal endpoints. */
    public static String safeLink(Object value) {
        String url=text(value,2000,true);
        try {
            URI uri=new URI(url);String host=uri.getHost();String path=uri.getPath()==null?"":uri.getPath().toLowerCase(Locale.ROOT);
            if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||uri.getPort()!=-1||host==null)
                throw error(400,"链接需为不含账号、参数、片段或端口的 HTTPS 公网地址");
            host=host.toLowerCase(Locale.ROOT);
            if(!host.matches("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\\.[a-z]{2,63}")||host.contains("..")||host.contains("xn--")||host.endsWith(".localhost")||host.endsWith(".local")||host.endsWith(".internal")||host.endsWith(".test")||host.endsWith(".invalid")||host.endsWith(".lan")||host.equals("localhost")||host.equals("metadata.google.internal")||host.endsWith(".nip.io")||host.endsWith(".sslip.io"))
                throw error(400,"链接不允许使用本机或内部地址");
            if(uri.getRawPath()!=null&&(uri.getRawPath().contains("%")||uri.getRawPath().contains("\\")))throw error(400,"链接路径不允许编码的内部资源");
            if(path.matches(".*(?:^|/)(?:api|ws|nodes|workspaces|organizations|artifacts|files|logs|board)(?:/.*)?"))throw error(400,"页面不能直接引用组织或内部接口");
            return uri.normalize().toASCIIString();
        } catch(java.net.URISyntaxException e) {throw error(400,"链接格式无效");}
    }
    public String write(Object value) {try{return json.writeValueAsString(value);}catch(Exception e){throw error(400,"内容无法编码");}}
    public List<Map<String,Object>> read(String value) {try{return json.readValue(value,new TypeReference<>(){});}catch(Exception e){throw new IllegalStateException("Stored page content is invalid",e);}}
}
