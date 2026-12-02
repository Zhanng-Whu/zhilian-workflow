package com.ainodes.modules.canvas.application;

import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.Edge;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeRepository;
import com.ainodes.platform.realtime.WebSocketService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Supplier;

/** One authoritative board per organization. All reads and writes retain workspace RLS. */
@Service
public class BoardService {
    public record Point(double x, double y) {}
    public record Group(String id, Point position, double width, double height, String label) {}
    public record Handles(String sh, String th) {}
    public record Layout(List<Group> groups, Map<String,String> memberships, Map<String,Handles> edgeHandles) {}
    public record SaveRequest(Long expectedRevision, Layout layout, Map<String,Point> nodePositions) {}
    public record Snapshot(String id, String workspaceId, long revision, Layout layout, List<Node> nodes,
                           List<Edge> edges, Set<String> capabilities, LocalDateTime updatedAt) {}
    private record Row(long revision, String json, LocalDateTime updatedAt) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final NodeRepository nodes;
    private final EdgeRepository edges;
    private final EntityManager em;
    private final WorkspaceAccessService access;
    private final WebSocketService realtime;

    public BoardService(JdbcTemplate jdbc, ObjectMapper mapper, NodeRepository nodes, EdgeRepository edges,
                        EntityManager em, WorkspaceAccessService access, WebSocketService realtime) {
        this.jdbc=jdbc; this.mapper=mapper; this.nodes=nodes; this.edges=edges; this.em=em; this.access=access; this.realtime=realtime;
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Snapshot snapshot() {
        String workspace = WorkspaceContext.requireWorkspaceId();
        var member = access.requireMember(workspace, WorkspaceContext.accountId());
        Row row = row(false);
        List<Node> ns = nodes.findAll();
        List<Edge> es = edges.findAll();
        return new Snapshot(workspace, workspace, row.revision(), normalize(readLayout(row.json()), ns, es), ns, es,
            new LinkedHashSet<>(access.capabilities(member)), row.updatedAt());
    }

    /** Existing topology controllers wrap their mutation in the same board version lock. */
    @Transactional
    public <T> T mutate(String ifMatch, Supplier<T> action) {
        access.requireCapability(WorkspaceContext.requireWorkspaceId(), WorkspaceContext.accountId(), "board.edit");
        checkRevision(row(true).revision(), parseRevision(ifMatch));
        T value = action.get();
        if (value instanceof org.springframework.http.ResponseEntity<?> response && response.getStatusCode().isError()) {
            org.springframework.transaction.interceptor.TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return value;
        }
        em.flush(); // Force topology triggers before reading the resulting revision.
        long committedRevision = currentRevision();
        realtime.pushWorkspaceEvent("board", Map.of("revision", committedRevision));
        if (value instanceof org.springframework.http.ResponseEntity<?> response) {
            // The response describes this transaction, never a later transaction's revision.
            @SuppressWarnings("unchecked") T versioned = (T) org.springframework.http.ResponseEntity.status(response.getStatusCode())
                .headers(response.getHeaders()).eTag(Long.toString(committedRevision)).body(response.getBody());
            return versioned;
        }
        return value;
    }

    @Transactional
    public Snapshot save(SaveRequest request) {
        if (request == null || request.expectedRevision() == null) throw missingVersion();
        access.requireCapability(WorkspaceContext.requireWorkspaceId(), WorkspaceContext.accountId(), "board.edit");
        checkRevision(row(true).revision(), request.expectedRevision());
        List<Node> ns = nodes.findAll();
        List<Edge> es = edges.findAll();
        Layout layout = validate(request.layout(), ns, es);
        Map<String,Point> positions = request.nodePositions() == null ? Map.of() : request.nodePositions();
        Set<String> validNodeIds = new HashSet<>(); ns.forEach(n -> validNodeIds.add(n.getId()));
        for (var entry : positions.entrySet()) {
            if (!validNodeIds.contains(entry.getKey())) throw invalid("节点不属于当前组织");
            validatePoint(entry.getValue());
        }
        Map<String,Group> groups = new HashMap<>(); layout.groups().forEach(g -> groups.put(g.id(),g));
        for (Node n : ns) {
            String groupId = layout.memberships().get(n.getId());
            n.setDepartmentId(groupId);
            n.setDepartmentName(groupId == null ? null : groups.get(groupId).label());
            Point point = positions.get(n.getId());
            if (point != null) { n.setPositionX(point.x()); n.setPositionY(point.y()); }
        }
        em.flush();
        jdbc.update("update organization_boards set layout_json=?, revision=revision+1, updated_at=clock_timestamp(), updated_by=? where workspace_id=?",
            writeLayout(layout), WorkspaceContext.accountId(), WorkspaceContext.requireWorkspaceId());
        notifyRevision();
        return snapshot();
    }

    /** Explicit AI department deletion; deleting its last node alone intentionally retains an empty department. */
    @Transactional
    public void removeDepartments(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) return;
        Row row = row(true);
        Layout layout = readLayout(row.json());
        Map<String,String> membership = new LinkedHashMap<>(layout.memberships());
        membership.entrySet().removeIf(e -> ids.contains(e.getValue()));
        Layout next = new Layout(layout.groups().stream().filter(g -> !ids.contains(g.id())).toList(), membership, layout.edgeHandles());
        jdbc.update("update organization_boards set layout_json=?, revision=revision+1, updated_at=clock_timestamp(), updated_by=? where workspace_id=?",
            writeLayout(next), WorkspaceContext.accountId(), WorkspaceContext.requireWorkspaceId());
        notifyRevision();
    }

    @Transactional
    public void mergeGeneratedDepartments(Collection<CanvasPlannerService.GeneratedDepartment> generated) {
        if (generated == null || generated.isEmpty()) return;
        Row row = row(true);
        Layout old = readLayout(row.json());
        Map<String,Group> groups = new LinkedHashMap<>(); old.groups().forEach(g -> groups.put(g.id(),g));
        for (var department : generated) groups.put(department.id(),new Group(department.id(),
            new Point(department.positionX(),department.positionY()), department.width(),department.height(),department.name()));
        Layout next = normalize(new Layout(new ArrayList<>(groups.values()),old.memberships(),old.edgeHandles()),nodes.findAll(),edges.findAll());
        jdbc.update("update organization_boards set layout_json=?, revision=revision+1, updated_at=clock_timestamp(), updated_by=? where workspace_id=?",
            writeLayout(next), WorkspaceContext.accountId(), WorkspaceContext.requireWorkspaceId());
        notifyRevision();
    }

    @Transactional
    public void removeDepartmentsByName(String name) {
        Layout layout = readLayout(row(true).json());
        removeDepartments(layout.groups().stream().filter(g -> Objects.equals(name,g.label())).map(Group::id).toList());
    }

    /** Called from a topology mutation so creation and visual endpoints commit together. */
    @Transactional
    public void setEdgeHandles(String edgeId, String sourceHandle, String targetHandle) {
        if (sourceHandle == null && targetHandle == null) return;
        for (String handle : Arrays.asList(sourceHandle,targetHandle))
            if (handle != null && !Set.of("top","right","bottom","left").contains(handle)) throw invalid("无效的连线端点");
        em.flush();
        if (!edges.existsById(edgeId)) throw invalid("连线不属于当前组织");
        Row row = row(true);
        Layout previous = readLayout(row.json());
        Map<String,Handles> handles = new LinkedHashMap<>(previous.edgeHandles());
        handles.put(edgeId,new Handles(sourceHandle,targetHandle));
        Layout next = new Layout(previous.groups(),previous.memberships(),handles);
        jdbc.update("update organization_boards set layout_json=?, revision=revision+1, updated_at=clock_timestamp(), updated_by=? where workspace_id=?",
            writeLayout(next),WorkspaceContext.accountId(),WorkspaceContext.requireWorkspaceId());
    }

    public void requireCurrentRevision(String expectedRevision) {
        access.requireCapability(WorkspaceContext.requireWorkspaceId(),WorkspaceContext.accountId(),"board.edit");
        checkRevision(currentRevision(),parseRevision(expectedRevision));
    }

    public long currentRevision() { return row(false).revision(); }
    private void notifyRevision() { realtime.pushWorkspaceEvent("board", Map.of("revision", currentRevision())); }
    private Row row(boolean lock) {
        List<Row> found = jdbc.query("select revision,layout_json,updated_at from organization_boards where workspace_id=?" + (lock ? " for update" : ""),
            (rs,i) -> new Row(rs.getLong(1),rs.getString(2),rs.getTimestamp(3).toLocalDateTime()), WorkspaceContext.requireWorkspaceId());
        if (found.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"组织面板不存在");
        return found.get(0);
    }
    public static long parseRevision(String value) {
        if (value == null || value.isBlank()) throw missingVersion();
        String normalized = value.trim();
        if (normalized.matches("\"[0-9]+\"")) normalized=normalized.substring(1,normalized.length()-1);
        try { long revision=Long.parseLong(normalized); if(revision < 0) throw new NumberFormatException(); return revision; }
        catch(NumberFormatException e) { throw invalid("无效的面板版本"); }
    }
    public static void checkRevision(long actual, long expected) {
        if (actual != expected) throw new ResponseStatusException(HttpStatus.CONFLICT,"其他成员已修改组织面板。请重新加载后再操作，本次修改未保存。");
    }
    private static ResponseStatusException missingVersion() { return new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED,"请先加载组织面板版本后再修改"); }
    private static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    private Layout readLayout(String value) {
        try { return mapper.readValue(value,Layout.class); }
        catch(Exception e) { throw new IllegalStateException("组织面板数据无法读取",e); }
    }
    private String writeLayout(Layout value) {
        try { return mapper.writeValueAsString(value); }
        catch(Exception e) { throw new IllegalStateException("组织面板数据无法保存",e); }
    }
    static void validatePoint(Point p) {
        if (p==null || !Double.isFinite(p.x()) || !Double.isFinite(p.y()) || Math.abs(p.x())>1_000_000 || Math.abs(p.y())>1_000_000) throw invalid("无效的画布坐标");
    }
    static Layout validate(Layout layout, List<Node> nodes, List<Edge> edges) {
        if(layout==null || layout.groups()==null || layout.memberships()==null || layout.edgeHandles()==null || layout.groups().size()>2000) throw invalid("无效的组织布局");
        Set<String> nodeIds=new HashSet<>(); nodes.forEach(n->nodeIds.add(n.getId()));
        Set<String> groupIds=new HashSet<>();
        List<Group> groups = new ArrayList<>();
        for(Group g:layout.groups()) {
            if(g==null || g.id()==null || !g.id().matches("[A-Za-z0-9_-]{1,100}") || nodeIds.contains(g.id()) || !groupIds.add(g.id()) || g.label()==null || g.label().isBlank() || g.label().trim().length()>120) throw invalid("无效或重复的部门");
            validatePoint(g.position());
            if(!Double.isFinite(g.width()) || !Double.isFinite(g.height()) || g.width()<150 || g.height()<80 || g.width()>20000 || g.height()>20000) throw invalid("部门尺寸超出范围");
            groups.add(new Group(g.id(),g.position(),g.width(),g.height(),g.label().trim()));
        }
        for(var e:layout.memberships().entrySet()) if(!nodeIds.contains(e.getKey()) || !groupIds.contains(e.getValue())) throw invalid("部门归属包含无权访问的节点或不存在的部门");
        Set<String> edgeKeys=new HashSet<>(); edges.forEach(e->edgeKeys.add(e.getId()));
        for(var e:layout.edgeHandles().entrySet()) {
            if(!edgeKeys.contains(e.getKey()) || e.getValue()==null) throw invalid("连线不属于当前组织");
            for(String handle:Arrays.asList(e.getValue().sh(),e.getValue().th())) if(handle!=null && !Set.of("top","right","bottom","left").contains(handle)) throw invalid("无效的连线端点");
        }
        return new Layout(groups,new LinkedHashMap<>(layout.memberships()),new LinkedHashMap<>(layout.edgeHandles()));
    }
    /** Project old/AI-created department fields without ever trusting browser-local layout. */
    static Layout normalize(Layout stored,List<Node> nodes,List<Edge> edges) {
        LinkedHashMap<String,Group> groups=new LinkedHashMap<>(); stored.groups().forEach(g->groups.put(g.id(),g));
        Map<String,String> memberships=new LinkedHashMap<>();
        Map<String,List<Node>> departments=new LinkedHashMap<>();
        nodes.stream().sorted(Comparator.comparing(Node::getId)).filter(n->n.getDepartmentId()!=null && !n.getDepartmentId().isBlank()).forEach(n->{memberships.put(n.getId(),n.getDepartmentId());departments.computeIfAbsent(n.getDepartmentId(),k->new ArrayList<>()).add(n);});
        departments.forEach((id,ns)->{
            String label=ns.stream().map(Node::getDepartmentName).filter(n->n!=null && !n.isBlank()).findFirst().orElse("部门");
            Group existing=groups.get(id);
            if(existing!=null) { groups.put(id,new Group(id,existing.position(),existing.width(),existing.height(),label)); return; }
            double x=ns.stream().mapToDouble(Node::getPositionX).min().orElse(0)-32;
            double y=ns.stream().mapToDouble(Node::getPositionY).min().orElse(0)-60;
            double maxX=ns.stream().mapToDouble(Node::getPositionX).max().orElse(0)+280;
            double maxY=ns.stream().mapToDouble(Node::getPositionY).max().orElse(0)+180;
            groups.put(id,new Group(id,new Point(x,y),Math.max(320,maxX-x),Math.max(220,maxY-y),label));
        });
        Map<String,Handles> handles=new LinkedHashMap<>(); edges.forEach(e->{if(stored.edgeHandles().containsKey(e.getId())) handles.put(e.getId(),stored.edgeHandles().get(e.getId()));});
        return new Layout(new ArrayList<>(groups.values()),memberships,handles);
    }
}
