package com.ainodes.modules.integration.xiaohongshu.application;

import com.ainodes.modules.publication.application.PublicationService;
import com.ainodes.modules.publication.domain.*;
import com.ainodes.modules.integration.xiaohongshu.domain.XiaohongshuReplyDraft;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;

@Service
public class XiaohongshuReviewBrowseService {
    private static final LocalDateTime UNKNOWN_TIME = LocalDateTime.of(1970,1,1,0,0);
    private final EntityManager em;
    private final ObjectMapper json;
    private final XiaohongshuService xhs;
    private final PublicationService publications;
    public XiaohongshuReviewBrowseService(EntityManager em,ObjectMapper json,XiaohongshuService xhs,PublicationService publications) {
        this.em=em;this.json=json;this.xhs=xhs;this.publications=publications;
    }
    public record Page<T>(List<T> items,String nextCursor,boolean hasMore,long pendingCount) {}
    public record Cursor(int version,String workspace,String node,String kind,String status,String at,String id) {}

    @Transactional(readOnly=true)
    public Page<Map<String,Object>> publications(String node,int limit,String before,String status) {
        Page<PublicationDraft> page=read(PublicationDraft.class,"publication",node,limit,before,status,PublicationDraft::getCreatedAt,PublicationDraft::getId);
        return new Page<>(publications.toViews(page.items()),page.nextCursor(),page.hasMore(),page.pendingCount());
    }
    @Transactional(readOnly=true)
    public Page<XiaohongshuReplyDraft> replies(String node,int limit,String before,String status) {
        return read(XiaohongshuReplyDraft.class,"reply",node,limit,before,status,XiaohongshuReplyDraft::getCreatedAt,XiaohongshuReplyDraft::getId);
    }
    private <T> Page<T> read(Class<T> type,String kind,String node,int limit,String before,String filter,
            Function<T,LocalDateTime> timestamp,Function<T,String> identity) {
        if(limit<1 || limit>50)throw new IllegalArgumentException("每页须为 1–50 条稿件");
        String status=Objects.toString(filter,"ALL");
        if(!status.equals("ALL"))try {PublicationStatus.valueOf(status);}catch(Exception e){throw new IllegalArgumentException("无效的稿件状态筛选");}
        String workspace=WorkspaceContext.requireWorkspaceId();
        Cursor cursor=decode(before,workspace,node,kind,status);
        xhs.assertXiaohongshuNode(node);
        CriteriaBuilder cb=em.getCriteriaBuilder();CriteriaQuery<T> query=cb.createQuery(type);Root<T> draft=query.from(type);
        List<Predicate> where=new ArrayList<>(List.of(cb.equal(draft.get("workspaceId"),workspace),cb.equal(draft.get("integrationNodeId"),node)));
        if(!status.equals("ALL"))where.add(cb.equal(draft.get("status"),PublicationStatus.valueOf(status)));
        Expression<LocalDateTime> at=draft.get("createdAt");
        if(cursor!=null) {
            LocalDateTime time=LocalDateTime.parse(cursor.at());
            where.add(cb.or(cb.lessThan(at,time),cb.and(cb.equal(at,time),cb.lessThan(draft.get("id"),cursor.id()))));
        }
        query.select(draft).where(where.toArray(Predicate[]::new)).orderBy(cb.desc(at),cb.desc(draft.get("id")));
        List<T> rows=new ArrayList<>(em.createQuery(query).setMaxResults(limit+1).getResultList());
        boolean more=rows.size()>limit;if(more)rows.remove(rows.size()-1);
        String next=null;
        if(more) {T last=rows.get(rows.size()-1);next=encode(new Cursor(1,workspace,node,kind,status,Objects.requireNonNullElse(timestamp.apply(last),UNKNOWN_TIME).toString(),identity.apply(last)));}
        CriteriaQuery<Long> count=cb.createQuery(Long.class);Root<T> pending=count.from(type);
        count.select(cb.count(pending)).where(cb.equal(pending.get("workspaceId"),workspace),cb.equal(pending.get("integrationNodeId"),node),cb.equal(pending.get("status"),PublicationStatus.PENDING_REVIEW));
        return new Page<>(rows,next,more,em.createQuery(count).getSingleResult());
    }
    private Cursor decode(String token,String workspace,String node,String kind,String status) {
        if(token==null || token.isBlank())return null;
        try {
            if(token.length()>4096)throw new IllegalArgumentException();
            Cursor c=json.readValue(Base64.getUrlDecoder().decode(token),Cursor.class);
            if(c.version()!=1 || !workspace.equals(c.workspace()) || !node.equals(c.node()) || !kind.equals(c.kind()) || !status.equals(c.status())
                    || c.id()==null || c.id().isBlank() || c.id().length()>255)throw new IllegalArgumentException();
            LocalDateTime.parse(c.at());return c;
        }catch(Exception e){throw new IllegalArgumentException("稿件分页已失效，请返回第一页重新读取");}
    }
    private String encode(Cursor value) {
        try{return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(value));}
        catch(Exception e){throw new IllegalStateException("无法生成稿件分页标记",e);}
    }
}
