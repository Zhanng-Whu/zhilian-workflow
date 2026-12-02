package com.ainodes.modules.collaboration.application;

import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.scheduling.domain.WorkTask;
import com.ainodes.modules.scheduling.domain.TaskStatus;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

/** Bounded keyset reads; concurrent inserts cannot shift older pages as OFFSET would. */
@Service
public class MessageBrowseService {
    private static final LocalDateTime UNKNOWN_TIME = LocalDateTime.of(1970,1,1,0,0);
    private final EntityManager em;
    private final ObjectMapper json;
    public MessageBrowseService(EntityManager em, ObjectMapper json) { this.em=em;this.json=json; }
    public record Page(List<Message> items, String nextCursor, boolean hasMore) {}
    public record Cursor(int version,String workspace,String query,String node,String at,String id) {}

    @Transactional(readOnly=true)
    public Page page(int limit,String before,String query,String node) {
        return readPage(limit,before,query,node,false);
    }

    @Transactional(readOnly=true)
    public Page approvals(int limit,String before,String node) {
        String account=WorkspaceContext.accountId();
        if(account==null || account.isBlank())throw new IllegalArgumentException("请先登录后查看待审批");
        return readPage(limit,before,account,node,true);
    }

    private Page readPage(int limit,String before,String query,String node,boolean approvals) {
        if(limit<1 || limit>100)throw new IllegalArgumentException("每页须为 1–100 条消息");
        String q=normalize(query,200),n=normalize(node,255),workspace=WorkspaceContext.requireWorkspaceId();
        int cursorVersion=approvals?2:1;
        Cursor cursor=decode(before,workspace,q,n,cursorVersion);
        CriteriaBuilder cb=em.getCriteriaBuilder();CriteriaQuery<Message> cq=cb.createQuery(Message.class);
        Root<Message> m=cq.from(Message.class);List<Predicate> predicates=new ArrayList<>();
        predicates.add(cb.equal(m.get("workspaceId"),workspace));
        Expression<LocalDateTime> at=cb.coalesce(m.get("createdAt"),cb.literal(UNKNOWN_TIME));
        if(cursor!=null){LocalDateTime time=LocalDateTime.parse(cursor.at());
            predicates.add(approvals
                ? cb.or(cb.greaterThan(at,time),cb.and(cb.equal(at,time),cb.greaterThan(m.get("id"),cursor.id())))
                : cb.or(cb.lessThan(at,time),cb.and(cb.equal(at,time),cb.lessThan(m.get("id"),cursor.id()))));}
        if(!n.isEmpty())predicates.add(approvals?cb.equal(m.get("toNodeId"),n):cb.or(cb.equal(m.get("fromNodeId"),n),cb.equal(m.get("toNodeId"),n)));
        if(approvals) {
            predicates.add(cb.equal(m.get("type"),MessageType.APPROVAL_REQUEST));
            predicates.add(cb.isFalse(m.get("processed")));
            Subquery<String> assigned=cq.subquery(String.class);Root<Node> human=assigned.from(Node.class);
            assigned.select(human.get("id")).where(cb.equal(human.get("workspaceId"),workspace),
                cb.equal(human.get("type"),NodeType.HUMAN),cb.equal(human.get("ownerAccountId"),q));
            predicates.add(m.get("toNodeId").in(assigned));
            Subquery<String> activeTask=cq.subquery(String.class);Root<WorkTask> task=activeTask.from(WorkTask.class);
            activeTask.select(task.get("id")).where(cb.equal(task.get("workspaceId"),workspace),
                cb.equal(task.get("id"),m.get("taskId")),cb.equal(task.get("instructionRevision"),m.get("instructionRevision")),
                cb.not(task.get("status").in(TaskStatus.DONE,TaskStatus.FAILED,TaskStatus.CANCELLED)));
            predicates.add(cb.or(cb.isNull(m.get("taskId")),cb.exists(activeTask)));
        } else if(!q.isEmpty()) {
            String pattern="%"+q.toLowerCase(Locale.ROOT).replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%";
            Subquery<String> named=cq.subquery(String.class);Root<Node> nodeRoot=named.from(Node.class);
            named.select(nodeRoot.get("id")).where(cb.equal(nodeRoot.get("workspaceId"),workspace),cb.like(cb.lower(nodeRoot.get("name")),pattern,'\\'));
            List<Predicate> text=new ArrayList<>(List.of(cb.like(cb.lower(m.get("content")),pattern,'\\'),cb.like(cb.lower(m.get("summary")),pattern,'\\'),m.get("fromNodeId").in(named),m.get("toNodeId").in(named)));
            Map<MessageType,String> labels=Map.of(MessageType.CHAT,"消息",MessageType.HELP_REQUEST,"求助",MessageType.APPROVAL_REQUEST,"审批请求",MessageType.APPROVAL_RESULT,"审批结果",MessageType.SYSTEM_ERROR,"系统错误");
            labels.forEach((type,label)->{if(label.contains(q))text.add(cb.equal(m.get("type"),type));});
            predicates.add(cb.or(text.toArray(Predicate[]::new)));
        }
        cq.select(m).where(predicates.toArray(Predicate[]::new)).orderBy(approvals?cb.asc(at):cb.desc(at),approvals?cb.asc(m.get("id")):cb.desc(m.get("id")));
        List<Message> rows=new ArrayList<>(em.createQuery(cq).setMaxResults(limit+1).getResultList());
        boolean more=rows.size()>limit;if(more)rows.remove(rows.size()-1);
        String next=null;
        if(more&&!rows.isEmpty()) {Message last=rows.get(rows.size()-1);
            next=encode(new Cursor(cursorVersion,workspace,q,n,Objects.requireNonNullElse(last.getCreatedAt(),UNKNOWN_TIME).toString(),last.getId()));}
        if(!approvals)Collections.reverse(rows);return new Page(rows,next,more);
    }
    private String normalize(String value,int max){String result=Objects.toString(value,"").trim();if(result.length()>max)throw new IllegalArgumentException("消息筛选条件过长");return result;}
    private Cursor decode(String token,String workspace,String q,String node,int version) {
        if(token==null||token.isBlank())return null;
        try {
            if(token.length()>4096)throw new IllegalArgumentException();
            Cursor c=json.readValue(Base64.getUrlDecoder().decode(token),Cursor.class);
            if(c.version()!=version||!workspace.equals(c.workspace())||!q.equals(c.query())||!node.equals(c.node())||c.id()==null||c.id().isBlank()||c.id().length()>255)throw new IllegalArgumentException();
            LocalDateTime.parse(c.at());return c;
        } catch(Exception e){throw new IllegalArgumentException("消息分页已失效，请重新加载当前筛选结果");}
    }
    private String encode(Cursor cursor){try{return Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(cursor));}catch(Exception e){throw new IllegalStateException("无法生成消息分页",e);}}
}
