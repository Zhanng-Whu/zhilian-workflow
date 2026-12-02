package com.ainodes.modules.canvas.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.ainodes.modules.agent.application.AIService;
import com.ainodes.modules.topology.domain.EdgeBlock;
import com.ainodes.modules.topology.domain.Edge;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.identity.infrastructure.persistence.AccountRepository;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeBlockRepository;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.topology.application.NodeService;
import com.ainodes.modules.workspace.application.ContainerService;
import com.ainodes.modules.workspace.application.WorkspaceService;
import com.ainodes.modules.canvas.application.CanvasPlannerService.CanvasGenerationResult;
import com.ainodes.modules.canvas.application.CanvasPlannerService.DeptMaterialization;
import com.ainodes.modules.canvas.application.CanvasPlannerService.GeneratedDepartment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * LLM 驱动的画布"重构式创造"：先 {@link #plan} 生成可预览的操作清单（不落库），
 * 用户确认后再 {@link #apply} 事务执行，返回完整新画布。复用 {@link CanvasPlannerService}
 * 的建节点/连线/部门预设逻辑与 {@link AIService} 的模型 Provider 客户端。
 */
@Service
public class CanvasEditorService {

    @FunctionalInterface
    public interface ProgressSink {
        void update(String phase, String detail, int progress, String status);
    }

    @Autowired private BoardService boardService;
    @Autowired private CanvasPlanningService planningService;
    @Autowired private NodeRepository nodeRepo;
    @Autowired private EdgeRepository edgeRepo;
    @Autowired private EdgeBlockRepository edgeBlockRepo;
    @Autowired private AccountRepository accountRepo;
    @Autowired private NodeService nodeService;
    @Autowired private AIService aiService;
    @Autowired private CanvasPlannerService planner;
    @Autowired private WorkspaceService workspaceService;
    @Autowired private ContainerService containerService;

    private final ObjectMapper mapper = new ObjectMapper();

    // 用于结果中部门包围盒计算（与前端卡片尺寸一致）
    private static final int NODE_W  = 260;
    private static final int NODE_H  = 160;
    private static final int BOX_PAD = 30;
    private static final int BOX_TOP = 52;
    private static final int BOX_BOT = 28;
    private static final int GROUP_GAP_X = 80;
    private static final int GROUP_GAP_Y = 70;
    private static final int NODE_GAP_X = 32;
    private static final int NODE_GAP_Y = 28;
    private static final int LAYOUT_START_X = 80;
    private static final int LAYOUT_START_Y = 80;
    private static final int DEPT_START_Y = 330;
    private static final Pattern MAX_AI_PER_DEPT_PATTERN = Pattern.compile(
        "(?:每.{0,8}部门|每个部门|每一个部门).{0,40}?(?:不超过|最多|至多|不多于|只能有不超过|只能有最多)\\s*(\\d+|[一二三四五六七八九十两])\\s*个?\\s*AI",
        Pattern.CASE_INSENSITIVE);

    /** 单条操作。字段按类型选用，未用到的为 null。department 语义见 update_node。 */
    public record CanvasOp(String type, String kind, String label, String ref, String nodeId,
                           String name, String nodeType, String prompt, String department,
                           Boolean deleteNodes, Integer roleCount, List<String> roles,
                           String source, String target, Double x, Double y) {}

    public record CanvasPlan(String summary, List<CanvasOp> operations, List<String> warnings) {}
    private record GenerationConstraints(Integer maxAiPerDepartment, boolean singleHuman,
                                         boolean managerEntry, boolean autoLayout, boolean addOnly) {
        static GenerationConstraints none() {
            return new GenerationConstraints(null, false, false, false, false);
        }
    }
    private record CorrectionStats(int created, int deleted, int connected, int disconnected, int updated,
                                   List<String> notes) {}
    private record NodePlacement(double x, double y, int movedNodes) {}
    private record CanvasRect(double x, double y, double width, double height) {}

    /**
     * 一键创造：必须走 LLM 规划，基于当前画布 + 用户提示词生成完整操作清单后直接落库。
     * 旧的关键词/预设生成只保留给底层辅助方法使用，不再作为 auto-create 的主路径。
     */
    public CanvasGenerationResult autoCreate(String description, String ownerAccountId) {
        return autoCreate(description, ownerAccountId, null);
    }

    public CanvasGenerationResult autoCreate(String description, String ownerAccountId, ProgressSink progress) {
        return autoCreate(description,ownerAccountId,progress,Long.toString(boardService.currentRevision()));
    }

    public CanvasGenerationResult autoCreate(String description, String ownerAccountId, ProgressSink progress, String expectedRevision) {
        return planningService.planAndApply(expectedRevision,
            () -> prepare(description,ownerAccountId,progress),
            prepared -> applyPrepared(prepared,ownerAccountId,progress));
    }

    private record PreparedPlan(GenerationConstraints constraints,CanvasPlan plan,CanvasPlan reviewed,List<String> chainSteps) {}
    private PreparedPlan prepare(String description,String ownerAccountId,ProgressSink progress) {
        GenerationConstraints constraints = parseConstraints(description);
        emit(progress, "读取当前画布", "整理现有节点、连线、部门结构和用户约束", 8, "RUNNING");
        CanvasPlan plan = plan(description, ownerAccountId, constraints);
        if (plan.operations().isEmpty()) {
            emit(progress, "生成失败", "AI 未生成任何可执行画布操作", 100, "FAILED");
            throw new RuntimeException(plan.warnings().isEmpty()
                ? "AI 未生成任何可执行画布操作"
                : String.join("；", plan.warnings()));
        }
        emit(progress, "生成结构方案", plan.summary(), 28, "RUNNING");

        List<String> chainSteps = new ArrayList<>();
        emit(progress, "约束审查", "检查真人入口、部门人数、管理岗职责和用户硬约束", 44, "RUNNING");
        CanvasPlan constraintReviewed;
        if (constraints.addOnly()) {
            constraintReviewed = plan;
            chainSteps.add("增量约束：只允许新增节点、部门和必要连线，已有结构保持不变。");
        } else {
            constraintReviewed = reviewPlan(
                "约束审查 AI",
                buildConstraintReviewPrompt(constraints),
                description,
                plan,
                constraints
            );
            chainSteps.add("约束审查 AI：" + constraintReviewed.summary());
        }
        emit(progress, "约束审查", constraintReviewed.summary(), 58, "RUNNING");

        emit(progress, "布局审查", "检查坐标、部门排布、节点间距和连线可读性", 68, "RUNNING");
        CanvasPlan layoutReviewed;
        if (constraints.addOnly()) {
            layoutReviewed = constraintReviewed;
            chainSteps.add("增量布局：新节点使用目标部门空闲位置，不移动已有节点和部门。");
        } else {
            layoutReviewed = reviewPlan(
                "布局审查 AI",
                buildLayoutReviewPrompt(),
                description,
                constraintReviewed,
                constraints
            );
            chainSteps.add("布局审查 AI：" + layoutReviewed.summary());
        }
        emit(progress, "布局审查", layoutReviewed.summary(), 78, "RUNNING");

        return new PreparedPlan(constraints,plan,layoutReviewed,chainSteps);
    }

    private CanvasGenerationResult applyPrepared(PreparedPlan prepared,String ownerAccountId,ProgressSink progress) {
        GenerationConstraints constraints=prepared.constraints();
        CanvasPlan plan=prepared.plan(), layoutReviewed=prepared.reviewed();
        List<String> chainSteps=prepared.chainSteps();
        emit(progress, "应用到画布", "创建节点、连线、工作区和部门", 86, "RUNNING");
        CanvasGenerationResult applied = apply(layoutReviewed.operations(), ownerAccountId, constraints);
        emit(progress, "同步前端状态", "后端已生成最新节点、连线和部门结果", 96, "RUNNING");
        List<String> steps = new ArrayList<>();
        steps.add("AI 基于当前画布和提示词生成结构方案：" + plan.summary());
        steps.addAll(chainSteps);
        if (!plan.warnings().isEmpty()) {
            steps.add("AI 规划警告：" + String.join("；", plan.warnings()));
        }
        if (!layoutReviewed.warnings().isEmpty()) {
            steps.add("AI 审查警告：" + String.join("；", layoutReviewed.warnings()));
        }
        steps.add("执行结果：" + applied.summary());
        steps.addAll(finalStructureSteps(applied));
        applied.steps().stream()
            .filter(step -> step.startsWith("约束校正"))
            .forEach(steps::add);
        CanvasGenerationResult result = new CanvasGenerationResult(
            "AI 一键创造完成：" + layoutReviewed.summary(),
            steps,
            applied.departments(),
            applied.nodes(),
            applied.edges()
        );
        emit(progress, "生成完成", result.summary(), 100, "SUCCESS");
        return result;
    }

    private void emit(ProgressSink progress, String phase, String detail, int progressValue, String status) {
        if (progress != null) {
            progress.update(phase, detail, progressValue, status);
        }
    }

    private List<String> finalStructureSteps(CanvasGenerationResult result) {
        Map<String, Node> byId = new HashMap<>();
        for (Node node : result.nodes()) byId.put(node.getId(), node);
        long humans = result.nodes().stream().filter(n -> n.getType() == NodeType.HUMAN).count();
        long ais = result.nodes().stream().filter(n -> n.getType() == NodeType.AI).count();
        List<String> steps = new ArrayList<>();
        steps.add("最终结构：" + humans + " 个真人节点、" + ais + " 个 AI 节点、"
            + result.departments().size() + " 个部门、" + result.edges().size() + " 条连线。");
        for (GeneratedDepartment dept : result.departments()) {
            long aiCount = dept.nodeIds().stream()
                .map(byId::get)
                .filter(node -> node != null && node.getType() == NodeType.AI)
                .count();
            steps.add(dept.name() + "：" + aiCount + " 个 AI");
        }
        return steps;
    }

    // ───────────────────────────── PLAN（只读） ─────────────────────────────

    public CanvasPlan plan(String description, String ownerAccountId) {
        return plan(description, ownerAccountId, GenerationConstraints.none());
    }

    private CanvasPlan plan(String description, String ownerAccountId, GenerationConstraints constraints) {
        String text = description == null ? "" : description.trim();
        if (text.isBlank()) {
            throw new RuntimeException("请输入要执行的画布调整目标");
        }
        if (ownerAccountId == null || ownerAccountId.isBlank() || !accountRepo.existsById(ownerAccountId)) {
            throw new RuntimeException("AI 规划需要有效登录账号作为默认责任人");
        }

        String user = "【当前画布】\n" + buildSnapshot() + "\n\n【用户指令】\n" + text + "\n\n请只输出 JSON。";
        JsonNode root = parseJson(aiService.planChat(buildSystemPrompt(constraints), user));
        return normalizePlanRoot(root, null, constraints.addOnly());
    }

    private CanvasPlan reviewPlan(String reviewerName, String systemPrompt, String description,
                                  CanvasPlan currentPlan, GenerationConstraints constraints) {
        String user = """
            【当前画布】
            %s

            【用户指令】
            %s

            【待审查方案】
            %s

            请输出修订后的完整 JSON 操作清单。必须保留仍然合理的操作；只修正违反职责的问题。
            """.formatted(buildSnapshot(), description == null ? "" : description, planJson(currentPlan));
        try {
            JsonNode root = parseJson(aiService.planChat(systemPrompt, user));
            CanvasPlan reviewed = normalizePlanRoot(root, reviewerName + "完成审查。", constraints.addOnly());
            if (reviewed.operations().isEmpty()) {
                List<String> warnings = new ArrayList<>(currentPlan.warnings());
                warnings.add(reviewerName + "未返回可执行操作，沿用上一版方案。");
                return new CanvasPlan(currentPlan.summary(), currentPlan.operations(), warnings);
            }
            List<String> warnings = new ArrayList<>(currentPlan.warnings());
            warnings.addAll(reviewed.warnings());
            return new CanvasPlan(reviewed.summary(), reviewed.operations(), warnings);
        } catch (Exception e) {
            List<String> warnings = new ArrayList<>(currentPlan.warnings());
            warnings.add(reviewerName + "失败，沿用上一版方案：" + e.getMessage());
            return new CanvasPlan(currentPlan.summary(), currentPlan.operations(), warnings);
        }
    }

    private String planJson(CanvasPlan plan) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(plan);
        } catch (Exception e) {
            return plan.toString();
        }
    }

    private CanvasPlan normalizePlanRoot(JsonNode root, String defaultSummary, boolean addOnly) {
        List<CanvasOp> ops = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        JsonNode warnNode = root.get("warnings");
        if (warnNode != null && warnNode.isArray()) warnNode.forEach(w -> warnings.add(w.asText()));

        List<Node> existing = nodeRepo.findAll();
        Map<String, Node> byId = new LinkedHashMap<>();
        Map<String, Node> byName = new LinkedHashMap<>();
        for (Node n : existing) { byId.put(n.getId(), n); byName.putIfAbsent(n.getName(), n); }
        Set<String> newRefs = new HashSet<>();

        JsonNode opsNode = root.get("operations");
        if (opsNode != null && opsNode.isArray()) {
            for (JsonNode on : opsNode) {
                String type = textOf(on, "type", "");
                if ("create_node".equals(type) || "create_department".equals(type)) {
                    String ref = textOf(on, "ref", "");
                    if (!ref.isBlank()) newRefs.add(ref);
                }
            }
            for (JsonNode on : opsNode) {
                CanvasOp op = normalizeForPlan(on, byId, byName, newRefs, warnings, addOnly);
                if (op != null) ops.add(op);
            }
        }

        if (ops.isEmpty() && warnings.isEmpty()) {
            warnings.add("未解析出任何可执行操作，请换一种说法或更具体地描述目标。");
        }
        String summary = textOf(root, "summary", "");
        if (summary.isBlank()) summary = defaultSummary != null ? defaultSummary : "共 " + ops.size() + " 步结构调整。";
        return new CanvasPlan(summary, ops, warnings);
    }

    private CanvasOp normalizeForPlan(JsonNode on, Map<String, Node> byId, Map<String, Node> byName,
                                      Set<String> newRefs, List<String> warnings, boolean addOnly) {
        String type = textOf(on, "type", "");
        if (addOnly && Set.of("delete_node", "update_node", "delete_edge", "delete_department").contains(type)) {
            warnings.add("增量添加模式已跳过非新增操作：" + type);
            return null;
        }
        switch (type) {
            case "create_node": {
                String name = textOf(on, "name", "");
                if (name.isBlank()) { warnings.add("跳过一个缺少 name 的新建节点操作"); return null; }
                String nt = textOf(on, "nodeType", "AI").toUpperCase();
                if (!nt.equals("AI") && !nt.equals("HUMAN")) nt = "AI";
                String ref = textOf(on, "ref", "");
                if (ref.isBlank()) ref = "new-" + (newRefs.size() + 1);
                newRefs.add(ref);
                String dept = optText(on, "department");
                String label = orGen(on, "新建" + ("HUMAN".equals(nt) ? "真人" : "AI") + "节点：" + name
                    + (dept != null ? "（" + dept + "）" : "（无部门）"));
                return new CanvasOp("create_node", "create", label, ref, null, name, nt,
                    optText(on, "prompt"), dept, null, null, null, null, null, dblOf(on, "x"), dblOf(on, "y"));
            }
            case "delete_node": {
                String token = firstNonBlank(textOf(on, "nodeId", ""), textOf(on, "name", ""));
                String id = resolveExistingId(token, byId, byName);
                if (id == null) { warnings.add("跳过删除：找不到节点 " + token); return null; }
                Node n = byId.get(id);
                return new CanvasOp("delete_node", "delete", orGen(on, "删除" + typeCn(n) + "节点：" + n.getName()),
                    null, id, n.getName(), n.getType().name(), null, null, null, null, null, null, null, null, null);
            }
            case "update_node": {
                String id = resolveExistingId(textOf(on, "nodeId", ""), byId, byName);
                if (id == null) { warnings.add("跳过调整：找不到节点 " + textOf(on, "nodeId", "")); return null; }
                Node n = byId.get(id);
                String newName = optText(on, "name");
                String deptField = null;
                if (on.has("department")) {
                    JsonNode dv = on.get("department");
                    deptField = (dv == null || dv.isNull() || dv.asText().isBlank()) ? "" : dv.asText();
                }
                Double x = dblOf(on, "x"), y = dblOf(on, "y");
                StringBuilder chg = new StringBuilder();
                if (newName != null) chg.append("改名→").append(newName).append(' ');
                if (deptField != null) chg.append(deptField.isEmpty() ? "移出部门 " : ("移入" + deptField + " "));
                if (x != null || y != null) chg.append("移动 ");
                String label = orGen(on, "调整节点：" + n.getName()
                    + (chg.length() > 0 ? "（" + chg.toString().trim() + "）" : ""));
                return new CanvasOp("update_node", "update", label, null, id, newName, null,
                    optText(on, "prompt"), deptField, null, null, null, null, null, x, y);
            }
            case "create_edge": {
                String s = textOf(on, "source", ""), t = textOf(on, "target", "");
                if (s.isBlank() || t.isBlank()) { warnings.add("跳过连线：缺少端点"); return null; }
                if (!isKnownToken(s, byId, byName, newRefs) || !isKnownToken(t, byId, byName, newRefs)) {
                    warnings.add("跳过连线：端点无法识别 " + s + " → " + t); return null;
                }
                String label = orGen(on, "连线：" + tokenLabel(s, byId, byName) + " → " + tokenLabel(t, byId, byName));
                return new CanvasOp("create_edge", "connect", label, null, null, null, null, null,
                    null, null, null, null, s, t, null, null);
            }
            case "delete_edge": {
                String s = resolveExistingId(textOf(on, "source", ""), byId, byName);
                String t = resolveExistingId(textOf(on, "target", ""), byId, byName);
                if (s == null || t == null) { warnings.add("跳过断开：端点不存在"); return null; }
                String label = orGen(on, "断开：" + byId.get(s).getName() + " → " + byId.get(t).getName());
                return new CanvasOp("delete_edge", "disconnect", label, null, null, null, null, null,
                    null, null, null, null, s, t, null, null);
            }
            case "create_department": {
                String name = textOf(on, "name", "");
                if (name.isBlank()) { warnings.add("跳过新建部门：缺少 name"); return null; }
                String ref = textOf(on, "ref", "");
                if (ref.isBlank()) ref = "dept-new-" + (newRefs.size() + 1);
                newRefs.add(ref);
                Integer rc = intOf(on, "roleCount");
                List<String> roles = strListOf(on, "roles");
                int count = roles != null ? roles.size() : (rc != null ? rc : -1);
                String label = orGen(on, "新建部门：" + name + (count > 0 ? "（" + count + " 个 AI）" : ""));
                return new CanvasOp("create_department", "create", label, ref, null, name, null, null,
                    name, null, rc, roles, null, null, dblOf(on, "x"), dblOf(on, "y"));
            }
            case "delete_department": {
                String dn = firstNonBlank(textOf(on, "department", ""), textOf(on, "name", ""));
                if (dn.isBlank()) { warnings.add("跳过删除部门：缺少名称"); return null; }
                boolean delNodes = boolOf(on, "deleteNodes", true);
                long cnt = nodeRepo.findAll().stream().filter(n -> dn.equals(n.getDepartmentName())).count();
                if (cnt == 0) { warnings.add("跳过删除部门：找不到部门 " + dn); return null; }
                String label = orGen(on, "删除部门：" + dn
                    + (delNodes ? "（含 " + cnt + " 个节点）" : "（仅解散，保留节点）"));
                return new CanvasOp("delete_department", "delete", label, null, null, dn, null, null,
                    dn, delNodes, null, null, null, null, null, null);
            }
            default:
                if (!type.isBlank()) warnings.add("跳过未知操作类型：" + type);
                return null;
        }
    }

    // ───────────────────────────── APPLY（事务执行） ─────────────────────────

    @Transactional
    public CanvasGenerationResult apply(List<?> rawOps, String ownerAccountId) {
        return apply(rawOps, ownerAccountId, GenerationConstraints.none());
    }

    @Transactional
    public CanvasGenerationResult apply(List<?> rawOps, String ownerAccountId, GenerationConstraints constraints) {
        if (ownerAccountId == null || ownerAccountId.isBlank() || !accountRepo.existsById(ownerAccountId)) {
            throw new RuntimeException("执行需要有效登录账号作为默认责任人");
        }
        List<CanvasOp> ops = new ArrayList<>();
        if (rawOps != null) {
            for (Object o : rawOps) {
                CanvasOp op = fromNode(mapper.valueToTree(o));
                if (constraints.addOnly() && !Set.of("create_node", "create_department", "create_edge")
                        .contains(op.type())) {
                    continue;
                }
                ops.add(op);
            }
        }

        Map<String, String> refToId = new HashMap<>();
        Map<String, String> deptNameToId = new HashMap<>();
        int created = 0, deleted = 0, connected = 0, disconnected = 0, updated = 0;
        // 1) 先建（部门 / 节点），登记 ref → 真实 id
        for (CanvasOp op : ops) {
            if ("create_department".equals(op.type())) {
                List<String> roles = (op.roles() != null && !op.roles().isEmpty())
                    ? op.roles() : planner.rolesForDepartment(op.name(), op.roleCount());
                if (constraints.maxAiPerDepartment() != null && roles.size() > constraints.maxAiPerDepartment()) {
                    roles = roles.stream().limit(constraints.maxAiPerDepartment()).toList();
                }
                String existingDeptId = findDepartmentId(op.name());
                if (existingDeptId != null) {
                    deptNameToId.put(op.name(), existingDeptId);
                    String leadId = findDepartmentLeadId(existingDeptId);
                    List<String> missingRoles = roles.stream()
                        .filter(role -> findExistingDepartmentRole(op.name(), role) == null)
                        .toList();
                    if (constraints.addOnly()) {
                        ensureDepartmentCapacity(op.name(), missingRoles.size(), constraints.maxAiPerDepartment());
                    }
                    for (String role : missingRoles) {
                        NodePlacement position = nextFreeDepartmentNodePosition(existingDeptId);
                        updated += position.movedNodes();
                        Node ai = planner.createNode(op.name() + "-" + role, NodeType.AI,
                            planner.buildPrompt(op.name(), role), position.x(), position.y(),
                            existingDeptId, op.name(), ownerAccountId);
                        workspaceService.createWorkspaceDir(ai.getId());

            // Execution containers are created lazily and removed after each command.
                        created++;
                        if (leadId == null) {
                            leadId = ai.getId();
                        } else if (!leadId.equals(ai.getId()) && planner.createEdgeIfMissing(leadId, ai.getId()) != null) {
                            connected++;
                        }
                    }
                    if (op.ref() != null && leadId != null) refToId.put(op.ref(), leadId);
                    continue;
                }
                int[] size = planner.departmentSize(roles.size());
                double x;
                double y;
                if (op.x() != null && op.y() != null && !constraints.addOnly()) {
                    x = op.x();
                    y = op.y();
                } else {
                    double[] position = nextFreeDepartmentOrigin(size[0], size[1]);
                    x = position[0];
                    y = position[1];
                }
                String departmentId = "dept-" + UUID.randomUUID();
                deptNameToId.put(op.name(), departmentId);
                DeptMaterialization m = planner.materializeDepartment(
                    departmentId, op.name(), roles, false, x, y, size[0], size[1], ownerAccountId);
                boardService.mergeGeneratedDepartments(List.of(m.department()));
                created += m.nodes().size();
                connected += m.edges().size();
                if (op.ref() != null && m.leadNodeId() != null) refToId.put(op.ref(), m.leadNodeId());
            } else if ("create_node".equals(op.type())) {
                NodeType t = "HUMAN".equalsIgnoreCase(op.nodeType()) ? NodeType.HUMAN : NodeType.AI;
                String deptName = (op.department() != null && !op.department().isBlank()) ? op.department() : null;
                String deptId = deptName != null ? deptIdForName(deptName, deptNameToId) : null;
                Node existing = constraints.addOnly() ? findExistingNode(op.name(), deptName) : null;
                if (existing == null && constraints.addOnly() && constraints.singleHuman() && t == NodeType.HUMAN) {
                    existing = nodeRepo.findAll().stream()
                        .filter(n -> n.getType() == NodeType.HUMAN)
                        .sorted(Comparator.comparing(Node::getCreatedAt))
                        .findFirst()
                        .orElse(null);
                }
                if (existing != null) {
                    if (op.ref() != null) refToId.put(op.ref(), existing.getId());
                    continue;
                }
                if (constraints.addOnly() && t == NodeType.AI && deptName != null) {
                    ensureDepartmentCapacity(deptName, 1, constraints.maxAiPerDepartment());
                }
                double x;
                double y;
                if (constraints.addOnly()) {
                    if (deptName != null) {
                        NodePlacement position = nextFreeDepartmentNodePosition(deptId);
                        x = position.x();
                        y = position.y();
                        updated += position.movedNodes();
                    } else {
                        double[] position = nextFreeTopLevelNodePosition();
                        x = position[0];
                        y = position[1];
                    }
                } else {
                    x = op.x() != null ? op.x() : nextFreeTopLevelNodePosition()[0];
                    y = op.y() != null ? op.y() : nextFreeTopLevelNodePosition()[1];
                }
                String prompt = t == NodeType.AI
                    ? planner.promptForAiNode(op.name(), deptName, op.prompt())
                    : op.prompt();
                Node n = planner.createNode(op.name(), t, prompt, x, y, deptId, deptName, ownerAccountId);
                if (t == NodeType.AI) {
                    workspaceService.createWorkspaceDir(n.getId());

            // Execution containers are created lazily and removed after each command.
                }
                created++;
                if (op.ref() != null) refToId.put(op.ref(), n.getId());
                if (constraints.addOnly() && t == NodeType.AI && deptId != null
                        && !hasPlannedEdge(op, ops)) {
                    String leadId = findDepartmentLeadIdExcluding(deptId, n.getId());
                    if (leadId != null && planner.createEdgeIfMissing(leadId, n.getId()) != null) connected++;
                }
            }
        }

        // 2) 调整节点
        for (CanvasOp op : ops) {
            if (!"update_node".equals(op.type())) continue;
            Node n = op.nodeId() == null ? null : nodeRepo.findById(op.nodeId()).orElse(null);
            if (n == null) continue;
            if (op.name() != null && !op.name().isBlank()) n.setName(op.name());
            if (op.prompt() != null && !op.prompt().isBlank()) {
                String responsibility = n.getType() == NodeType.AI
                    ? planner.promptForAiNode(n.getName(), n.getDepartmentName(), op.prompt())
                    : op.prompt();
                nodeService.updateResponsibility(n, responsibility);
            }
            if (op.department() != null) {
                if (op.department().isBlank()) { n.setDepartmentId(null); n.setDepartmentName(null); }
                else { n.setDepartmentName(op.department()); n.setDepartmentId(deptIdForName(op.department(), deptNameToId)); }
            }
            if (op.x() != null) n.setPositionX(op.x());
            if (op.y() != null) n.setPositionY(op.y());
            nodeRepo.save(n);
            updated++;
        }

        // 3) 删除部门（含节点 / 仅解散）
        for (CanvasOp op : ops) {
            if (!"delete_department".equals(op.type())) continue;
            String dn = op.department() != null ? op.department() : op.name();
            if (dn == null) continue;
            List<Node> members = nodeRepo.findAll().stream()
                .filter(n -> dn.equals(n.getDepartmentName())).toList();
            boardService.removeDepartmentsByName(dn);
            boardService.removeDepartments(members.stream().map(Node::getDepartmentId).filter(java.util.Objects::nonNull).distinct().toList());
            boolean delNodes = op.deleteNodes() == null || op.deleteNodes();
            if (delNodes) {
                for (Node n : members) { nodeService.deleteNode(n.getId()); deleted++; }
            } else {
                for (Node n : members) { n.setDepartmentId(null); n.setDepartmentName(null); nodeRepo.save(n); }
            }
        }

        // 4) 删除节点
        for (CanvasOp op : ops) {
            if (!"delete_node".equals(op.type())) continue;
            if (op.nodeId() != null && nodeRepo.existsById(op.nodeId())) {
                nodeService.deleteNode(op.nodeId());
                deleted++;
            }
        }

        // 5) 断开连线
        for (CanvasOp op : ops) {
            if (!"delete_edge".equals(op.type())) continue;
            String s = resolveId(op.source(), refToId), t = resolveId(op.target(), refToId);
            if (s == null || t == null) continue;
            List<Edge> between = edgeRepo.findBetweenNodes(s, t).stream()
                .filter(e -> e.getSourceNodeId().equals(s) && e.getTargetNodeId().equals(t)).toList();
            if (!between.isEmpty()) {
                blockPair(s, t);
                edgeRepo.deleteAll(between);
                disconnected += between.size();
            }
        }

        // 6) 新增连线
        for (CanvasOp op : ops) {
            if (!"create_edge".equals(op.type())) continue;
            String s = resolveId(op.source(), refToId), t = resolveId(op.target(), refToId);
            if (s == null || t == null || s.equals(t)) continue;
            if (!nodeRepo.existsById(s) || !nodeRepo.existsById(t)) continue;
            if (planner.createEdgeIfMissing(s, t) != null) connected++;
        }

        CorrectionStats corrections = enforceConstraints(constraints, ownerAccountId);
        return buildResult(
            created + corrections.created(),
            deleted + corrections.deleted(),
            connected + corrections.connected(),
            disconnected + corrections.disconnected(),
            updated + corrections.updated(),
            corrections.notes()
        );
    }

    // ───────────────────────────── helpers ─────────────────────────────

    private CanvasGenerationResult buildResult(int created, int deleted, int connected, int disconnected, int updated) {
        return buildResult(created, deleted, connected, disconnected, updated, List.of());
    }

    private void blockPair(String nodeA, String nodeB) {
        String[] pair = normalizedPair(nodeA, nodeB);
        if (edgeBlockRepo.findByNodeAIdAndNodeBId(pair[0], pair[1]).isPresent()) return;
        EdgeBlock block = new EdgeBlock();
        block.setId(UUID.randomUUID().toString());
        block.setNodeAId(pair[0]);
        block.setNodeBId(pair[1]);
        edgeBlockRepo.save(block);
    }

    private String[] normalizedPair(String nodeA, String nodeB) {
        if (nodeA.compareTo(nodeB) <= 0) return new String[]{nodeA, nodeB};
        return new String[]{nodeB, nodeA};
    }

    private CanvasGenerationResult buildResult(int created, int deleted, int connected, int disconnected, int updated,
                                               List<String> correctionNotes) {
        List<Node> nodes = nodeRepo.findAll();
        List<Edge> edges = edgeRepo.findAll();
        List<GeneratedDepartment> depts = buildDepartments(nodes);
        boardService.mergeGeneratedDepartments(depts);
        List<String> steps = new ArrayList<>(List.of(
            "新建 " + created + " 个节点",
            "删除 " + deleted + " 个节点",
            "新增 " + connected + " 条连线，断开 " + disconnected + " 条",
            "调整 " + updated + " 个节点"));
        steps.addAll(correctionNotes);
        String summary = "结构调整完成：新建 " + created + " / 删除 " + deleted
            + " 个节点，连线 +" + connected + " / -" + disconnected + "，调整 " + updated + " 个。";
        return new CanvasGenerationResult(summary, steps, depts, nodes, edges);
    }

    private CorrectionStats enforceConstraints(GenerationConstraints constraints, String ownerAccountId) {
        int created = 0, deleted = 0, connected = 0, disconnected = 0, updated = 0;
        List<String> notes = new ArrayList<>();

        Node manager = null;
        if (constraints.managerEntry() && !constraints.addOnly()) {
            List<Node> managers = nodeRepo.findAll().stream()
                .filter(n -> n.getType() == NodeType.AI && n.getName() != null && n.getName().contains("总经理"))
                .sorted(Comparator.comparing(Node::getCreatedAt))
                .toList();
            if (managers.isEmpty()) {
                manager = planner.createNode("总经理", NodeType.AI,
                    "你是总经理节点，作为唯一入口负责接收真人任务、澄清目标、设计部门分工和验收标准、并行协调各部门 AI、验收下游结果并向真人结构化汇报。你不亲自包办产品、设计、开发、测试和文档执行；向部门负责人分配任务时，要求负责人继续完成部门内专业分工。",
                    LAYOUT_START_X + NODE_W + GROUP_GAP_X, LAYOUT_START_Y, null, null, ownerAccountId);
                workspaceService.createWorkspaceDir(manager.getId());

            // Execution containers are created lazily and removed after each command.
                created++;
                notes.add("约束校正：补充总经理入口节点。");
            } else {
                manager = managers.get(0);
                for (int i = 1; i < managers.size(); i++) {
                    nodeService.deleteNode(managers.get(i).getId());
                    deleted++;
                }
                if (managers.size() > 1) notes.add("约束校正：删除重复总经理节点。");
            }
            if (manager.getDepartmentId() != null || manager.getDepartmentName() != null) {
                manager.setDepartmentId(null);
                manager.setDepartmentName(null);
                nodeRepo.save(manager);
                updated++;
            }
        }

        Node human = null;
        if (constraints.singleHuman() && !constraints.addOnly()) {
            List<Node> humans = nodeRepo.findAll().stream()
                .filter(n -> n.getType() == NodeType.HUMAN)
                .sorted(Comparator.comparing(Node::getCreatedAt))
                .toList();
            if (humans.isEmpty()) {
                human = planner.createNode("真人操作者", NodeType.HUMAN,
                    "你是真人操作入口，只负责向总经理下发任务并接收最终结果。",
                    LAYOUT_START_X, LAYOUT_START_Y, null, null, ownerAccountId);
                created++;
                notes.add("约束校正：补充唯一真人节点。");
            } else {
                human = humans.get(0);
                for (int i = 1; i < humans.size(); i++) {
                    nodeService.deleteNode(humans.get(i).getId());
                    deleted++;
                }
                if (humans.size() > 1) notes.add("约束校正：删除多余真人节点，仅保留一个。");
            }
            if (human.getDepartmentId() != null || human.getDepartmentName() != null) {
                human.setDepartmentId(null);
                human.setDepartmentName(null);
                nodeRepo.save(human);
                updated++;
            }
        }

        if (constraints.managerEntry() && constraints.singleHuman() && !constraints.addOnly()
                && manager != null && human != null) {
            List<Edge> humanEdges = edgeRepo.findBySourceNodeIdOrTargetNodeId(human.getId(), human.getId());
            for (Edge edge : humanEdges) {
                boolean allowed = edge.getSourceNodeId().equals(human.getId()) && edge.getTargetNodeId().equals(manager.getId());
                if (!allowed) {
                    edgeRepo.delete(edge);
                    disconnected++;
                }
            }
            if (planner.createEdgeIfMissing(human.getId(), manager.getId()) != null) connected++;
            notes.add("约束校正：真人节点只连接总经理。");
        }

        if (constraints.managerEntry() && !constraints.addOnly() && manager != null) {
            int fanout = connectManagerFanout(manager);
            if (fanout > 0) {
                connected += fanout;
                notes.add("约束校正：总经理已连接各部门关键 AI，支持并行分派。");
            }
        }

        if (constraints.maxAiPerDepartment() != null && !constraints.addOnly()) {
            Map<String, List<Node>> aiByDept = new LinkedHashMap<>();
            for (Node node : nodeRepo.findAll()) {
                if (node.getType() != NodeType.AI) continue;
                String dept = node.getDepartmentName();
                if (dept == null || dept.isBlank()) continue;
                aiByDept.computeIfAbsent(dept, k -> new ArrayList<>()).add(node);
            }
            for (Map.Entry<String, List<Node>> entry : aiByDept.entrySet()) {
                List<Node> members = entry.getValue().stream()
                    .sorted(Comparator.comparing(Node::getCreatedAt))
                    .toList();
                for (int i = constraints.maxAiPerDepartment(); i < members.size(); i++) {
                    nodeService.deleteNode(members.get(i).getId());
                    deleted++;
                }
                if (members.size() > constraints.maxAiPerDepartment()) {
                    notes.add("约束校正：" + entry.getKey() + " 超过 "
                        + constraints.maxAiPerDepartment() + " 个 AI，已删除超额节点。");
                }
            }
        }

        if (constraints.autoLayout()) {
            int moved = autoLayout();
            if (moved > 0) {
                updated += moved;
                notes.add("约束校正：已重新排列节点和部门，避免部门重叠。");
            }
        }

        return new CorrectionStats(created, deleted, connected, disconnected, updated, notes);
    }

    private int connectManagerFanout(Node manager) {
        if (manager == null) return 0;
        Map<String, List<Node>> aiByDept = new LinkedHashMap<>();
        List<Node> fallback = new ArrayList<>();
        for (Node node : nodeRepo.findAll()) {
            if (node.getType() != NodeType.AI || node.getId().equals(manager.getId())) continue;
            String dept = node.getDepartmentId();
            if (dept != null && !dept.isBlank()) {
                aiByDept.computeIfAbsent(dept, ignored -> new ArrayList<>()).add(node);
            } else {
                fallback.add(node);
            }
        }

        List<Node> targets = new ArrayList<>();
        for (List<Node> members : aiByDept.values()) {
            members.stream()
                .sorted(Comparator.comparing(Node::getCreatedAt))
                .findFirst()
                .ifPresent(targets::add);
        }
        if (targets.isEmpty()) {
            targets.addAll(fallback.stream()
                .sorted(Comparator.comparing(Node::getCreatedAt))
                .limit(6)
                .toList());
        }

        int connected = 0;
        for (Node target : targets) {
            if (planner.createEdgeIfMissing(manager.getId(), target.getId()) != null) connected++;
        }
        return connected;
    }

    private GenerationConstraints parseConstraints(String description) {
        String text = description == null ? "" : description;
        Integer maxAiPerDepartment = null;
        Matcher matcher = MAX_AI_PER_DEPT_PATTERN.matcher(text);
        if (matcher.find()) {
            maxAiPerDepartment = parseCount(matcher.group(1));
        }
        boolean singleHuman = containsAny(text,
            "必须只有一个真人", "只有一个真人", "一个真人节点", "真人节点只存在一个", "真人只存在一个", "唯一真人");
        boolean managerEntry = text.contains("总经理") && containsAny(text,
            "唯一入口", "直接连接", "信息分发", "任务拆解", "协调", "验收", "由总经理发起");
        boolean addOnly = containsAny(text,
            "创建", "新建", "生成", "新增", "添加", "增加", "补充", "扩展", "搭建", "建立")
            && !containsAny(text,
            "删除", "移除", "修改", "改名", "调整", "重构", "重建", "重新生成", "重新设计",
            "替换", "清空", "重新布局", "整理布局", "重新排列");
        boolean autoLayout = containsAny(text, "自动布局", "重新布局", "整理布局", "调整布局", "重新排列");
        return new GenerationConstraints(maxAiPerDepartment, singleHuman, managerEntry, autoLayout, addOnly);
    }

    private int parseCount(String raw) {
        try {
            return Math.max(1, Math.min(20, Integer.parseInt(raw)));
        } catch (Exception ignored) {
            return switch (raw) {
                case "一" -> 1;
                case "二", "两" -> 2;
                case "三" -> 3;
                case "四" -> 4;
                case "五" -> 5;
                case "六" -> 6;
                case "七" -> 7;
                case "八" -> 8;
                case "九" -> 9;
                case "十" -> 10;
                default -> 3;
            };
        }
    }

    private int autoLayout() {
        List<Node> nodes = nodeRepo.findAll();
        Map<String, List<Node>> byDept = new LinkedHashMap<>();
        List<Node> topLevel = new ArrayList<>();
        for (Node node : nodes) {
            String deptId = node.getDepartmentId();
            if (deptId == null || deptId.isBlank()) topLevel.add(node);
            else byDept.computeIfAbsent(deptId, k -> new ArrayList<>()).add(node);
        }

        int moved = 0;
        topLevel.sort(Comparator
            .comparingInt((Node n) -> n.getType() == NodeType.HUMAN ? 0 : (n.getName() != null && n.getName().contains("总经理") ? 1 : 2))
            .thenComparing(Node::getCreatedAt));
        for (int i = 0; i < topLevel.size(); i++) {
            Node node = topLevel.get(i);
            double x = LAYOUT_START_X + i * (NODE_W + GROUP_GAP_X);
            double y = LAYOUT_START_Y;
            if (moveNode(node, x, y)) moved++;
        }

        List<List<Node>> departments = new ArrayList<>(byDept.values());
        departments.sort(Comparator.comparing(members -> members.stream()
            .map(Node::getDepartmentName)
            .filter(name -> name != null && !name.isBlank())
            .findFirst()
            .orElse("")));

        double[] colY = { DEPT_START_Y, DEPT_START_Y };
        double col0X = LAYOUT_START_X;
        double col1X = LAYOUT_START_X + groupWidth(3) + GROUP_GAP_X;
        for (int i = 0; i < departments.size(); i++) {
            List<Node> members = departments.get(i).stream()
                .sorted(Comparator.comparing(Node::getCreatedAt))
                .toList();
            int col = i % 2;
            double groupX = col == 0 ? col0X : col1X;
            double groupY = colY[col];
            for (int j = 0; j < members.size(); j++) {
                int nodeCol = j % 3;
                int nodeRow = j / 3;
                double x = groupX + BOX_PAD + nodeCol * (NODE_W + NODE_GAP_X);
                double y = groupY + BOX_TOP + nodeRow * (NODE_H + NODE_GAP_Y);
                if (moveNode(members.get(j), x, y)) moved++;
            }
            colY[col] += groupHeight(members.size()) + GROUP_GAP_Y;
        }
        return moved;
    }

    private String findDepartmentId(String departmentName) {
        if (departmentName == null || departmentName.isBlank()) return null;
        return nodeRepo.findAll().stream()
            .filter(n -> departmentName.equals(n.getDepartmentName()))
            .map(Node::getDepartmentId)
            .filter(id -> id != null && !id.isBlank())
            .findFirst()
            .orElse(null);
    }

    private String findDepartmentLeadId(String departmentId) {
        if (departmentId == null || departmentId.isBlank()) return null;
        return nodeRepo.findAll().stream()
            .filter(n -> departmentId.equals(n.getDepartmentId()) && n.getType() == NodeType.AI)
            .sorted(Comparator.comparing(Node::getCreatedAt))
            .map(Node::getId)
            .findFirst()
            .orElseGet(() -> nodeRepo.findAll().stream()
                .filter(n -> departmentId.equals(n.getDepartmentId()))
                .sorted(Comparator.comparing(Node::getCreatedAt))
                .map(Node::getId)
                .findFirst()
                .orElse(null));
    }

    private String findDepartmentLeadIdExcluding(String departmentId, String excludedNodeId) {
        return nodeRepo.findAll().stream()
            .filter(n -> departmentId.equals(n.getDepartmentId()))
            .filter(n -> n.getType() == NodeType.AI)
            .filter(n -> !n.getId().equals(excludedNodeId))
            .sorted(Comparator.comparing(Node::getCreatedAt))
            .map(Node::getId)
            .findFirst()
            .orElse(null);
    }

    private boolean hasPlannedEdge(CanvasOp nodeOp, List<CanvasOp> operations) {
        if (nodeOp.ref() == null || nodeOp.ref().isBlank()) return false;
        return operations.stream()
            .filter(op -> "create_edge".equals(op.type()))
            .anyMatch(op -> nodeOp.ref().equals(op.source()) || nodeOp.ref().equals(op.target()));
    }

    private Node findExistingNode(String name, String departmentName) {
        if (name == null || name.isBlank()) return null;
        String prefixedName = departmentName == null ? name : departmentName + "-" + name;
        String unprefixedName = departmentName != null && name.startsWith(departmentName + "-")
            ? name.substring(departmentName.length() + 1)
            : name;
        return nodeRepo.findAll().stream()
            .filter(n -> name.equals(n.getName()) || prefixedName.equals(n.getName()) || unprefixedName.equals(n.getName()))
            .filter(n -> departmentName == null
                ? (n.getDepartmentName() == null || n.getDepartmentName().isBlank())
                : departmentName.equals(n.getDepartmentName()))
            .findFirst()
            .orElse(null);
    }

    private Node findExistingDepartmentRole(String departmentName, String role) {
        if (departmentName == null || role == null) return null;
        String materializedName = departmentName + "-" + role;
        return nodeRepo.findAll().stream()
            .filter(n -> departmentName.equals(n.getDepartmentName()))
            .filter(n -> role.equals(n.getName()) || materializedName.equals(n.getName()))
            .findFirst()
            .orElse(null);
    }

    private void ensureDepartmentCapacity(String departmentName, int requested,
                                          Integer maxAiPerDepartment) {
        if (requested <= 0 || maxAiPerDepartment == null) return;
        long existing = nodeRepo.findAll().stream()
            .filter(n -> n.getType() == NodeType.AI)
            .filter(n -> departmentName.equals(n.getDepartmentName()))
            .count();
        if (existing + requested > maxAiPerDepartment) {
            throw new RuntimeException(departmentName + "已有 " + existing + " 个 AI，新增 " + requested
                + " 个会超过每部门最多 " + maxAiPerDepartment + " 个 AI 的限制");
        }
    }

    private double[] nextFreeDepartmentOrigin(int width, int height) {
        List<Node> nodes = nodeRepo.findAll();
        List<CanvasRect> occupied = new ArrayList<>();
        buildDepartments(nodes).forEach(dept -> occupied.add(
            new CanvasRect(dept.positionX(), dept.positionY(), dept.width(), dept.height())));
        nodes.stream()
            .filter(n -> n.getDepartmentId() == null || n.getDepartmentId().isBlank())
            .forEach(n -> occupied.add(new CanvasRect(
                n.getPositionX(), n.getPositionY(), NODE_W, NODE_H)));

        double columnWidth = groupWidth(3) + GROUP_GAP_X;
        double rowStep = Math.max(groupHeight(3), height) + GROUP_GAP_Y;
        for (int row = 0; row < occupied.size() + 20; row++) {
            for (int col = 0; col < 2; col++) {
                double x = LAYOUT_START_X + col * columnWidth;
                double y = DEPT_START_Y + row * rowStep;
                boolean collision = occupied.stream().anyMatch(rect -> rectanglesOverlap(
                    x - GROUP_GAP_X / 2.0, y - GROUP_GAP_Y / 2.0,
                    width + GROUP_GAP_X, height + GROUP_GAP_Y,
                    rect.x(), rect.y(), rect.width(), rect.height()));
                if (!collision) return new double[]{x, y};
            }
        }
        return new double[]{LAYOUT_START_X, DEPT_START_Y + (occupied.size() + 20) * rowStep};
    }

    private NodePlacement nextFreeDepartmentNodePosition(String departmentId) {
        List<Node> members = nodeRepo.findAll().stream()
            .filter(n -> departmentId != null && departmentId.equals(n.getDepartmentId()))
            .toList();
        double originX;
        double originY;
        if (members.isEmpty()) {
            int[] size = planner.departmentSize(1);
            double[] origin = nextFreeDepartmentOrigin(size[0], size[1]);
            originX = origin[0];
            originY = origin[1];
        } else {
            originX = members.stream().mapToDouble(Node::getPositionX).min().orElse(LAYOUT_START_X) - BOX_PAD;
            originY = members.stream().mapToDouble(Node::getPositionY).min().orElse(DEPT_START_Y + BOX_TOP) - BOX_TOP;
        }

        for (int index = 0; index < members.size() + 20; index++) {
            int col = index % 3;
            int row = index / 3;
            double x = originX + BOX_PAD + col * (NODE_W + NODE_GAP_X);
            double y = originY + BOX_TOP + row * (NODE_H + NODE_GAP_Y);
            boolean occupied = members.stream().anyMatch(n -> rectanglesOverlap(
                x, y, NODE_W, NODE_H, n.getPositionX(), n.getPositionY(), NODE_W, NODE_H));
            if (!occupied) {
                int moved = makeRoomForDepartmentNode(departmentId, x, y);
                return new NodePlacement(x, y, moved);
            }
        }
        return new NodePlacement(originX + BOX_PAD, originY + BOX_TOP, 0);
    }

    private int makeRoomForDepartmentNode(String departmentId, double nodeX, double nodeY) {
        List<GeneratedDepartment> departments = buildDepartments(nodeRepo.findAll());
        GeneratedDepartment target = departments.stream()
            .filter(dept -> dept.id().equals(departmentId))
            .findFirst()
            .orElse(null);
        if (target == null) return 0;

        double left = Math.min(target.positionX(), nodeX - BOX_PAD);
        double right = Math.max(target.positionX() + target.width(), nodeX + NODE_W + BOX_PAD);
        double top = Math.min(target.positionY(), nodeY - BOX_TOP);
        double bottom = Math.max(target.positionY() + target.height(), nodeY + NODE_H + BOX_BOT);
        double cursorTop = bottom + GROUP_GAP_Y;
        int moved = 0;

        List<GeneratedDepartment> below = departments.stream()
            .filter(dept -> !dept.id().equals(departmentId))
            .filter(dept -> dept.positionY() >= top)
            .filter(dept -> horizontalRangesOverlap(
                left, right, dept.positionX(), dept.positionX() + dept.width()))
            .sorted(Comparator.comparingDouble(GeneratedDepartment::positionY))
            .toList();
        for (GeneratedDepartment dept : below) {
            double newTop = Math.max(dept.positionY(), cursorTop);
            double dy = newTop - dept.positionY();
            if (dy > 0.1) {
                for (String nodeId : dept.nodeIds()) {
                    Node node = nodeRepo.findById(nodeId).orElse(null);
                    if (node != null && moveNode(node, node.getPositionX(), node.getPositionY() + dy)) moved++;
                }
            }
            cursorTop = newTop + dept.height() + GROUP_GAP_Y;
        }
        return moved;
    }

    private boolean horizontalRangesOverlap(double leftA, double rightA, double leftB, double rightB) {
        return leftA < rightB && rightA > leftB;
    }

    private double[] nextFreeTopLevelNodePosition() {
        List<Node> nodes = nodeRepo.findAll();
        List<CanvasRect> departments = buildDepartments(nodes).stream()
            .map(dept -> new CanvasRect(dept.positionX(), dept.positionY(), dept.width(), dept.height()))
            .toList();
        for (int index = 0; index < nodes.size() + 20; index++) {
            double x = LAYOUT_START_X + index * (NODE_W + GROUP_GAP_X);
            double y = LAYOUT_START_Y;
            boolean nodeOccupied = nodes.stream().anyMatch(n -> rectanglesOverlap(
                x, y, NODE_W, NODE_H, n.getPositionX(), n.getPositionY(), NODE_W, NODE_H));
            boolean departmentOccupied = departments.stream().anyMatch(rect -> rectanglesOverlap(
                x, y, NODE_W, NODE_H, rect.x(), rect.y(), rect.width(), rect.height()));
            if (!nodeOccupied && !departmentOccupied) return new double[]{x, y};
        }
        return new double[]{LAYOUT_START_X, LAYOUT_START_Y};
    }

    private boolean rectanglesOverlap(double ax, double ay, double aw, double ah,
                                      double bx, double by, double bw, double bh) {
        return ax < bx + bw && ax + aw > bx && ay < by + bh && ay + ah > by;
    }

    private boolean moveNode(Node node, double x, double y) {
        if (Math.abs(node.getPositionX() - x) < 0.1 && Math.abs(node.getPositionY() - y) < 0.1) {
            return false;
        }
        node.setPositionX(x);
        node.setPositionY(y);
        nodeRepo.save(node);
        return true;
    }

    private int groupWidth(int nodeCount) {
        int usedCols = Math.max(1, Math.min(3, nodeCount));
        return BOX_PAD * 2 + usedCols * NODE_W + Math.max(0, usedCols - 1) * NODE_GAP_X;
    }

    private int groupHeight(int nodeCount) {
        int rows = Math.max(1, (int) Math.ceil(Math.max(1, nodeCount) / 3.0));
        return BOX_TOP + rows * NODE_H + Math.max(0, rows - 1) * NODE_GAP_Y + BOX_BOT;
    }

    private List<GeneratedDepartment> buildDepartments(List<Node> nodes) {
        Map<String, List<Node>> byDept = new LinkedHashMap<>();
        Map<String, String> idName = new HashMap<>();
        for (Node n : nodes) {
            String did = n.getDepartmentId();
            if (did == null || did.isBlank()) continue;
            byDept.computeIfAbsent(did, k -> new ArrayList<>()).add(n);
            if (n.getDepartmentName() != null) idName.putIfAbsent(did, n.getDepartmentName());
        }
        List<GeneratedDepartment> out = new ArrayList<>();
        for (Map.Entry<String, List<Node>> e : byDept.entrySet()) {
            List<Node> members = e.getValue();
            double minX = members.stream().mapToDouble(Node::getPositionX).min().orElse(0);
            double minY = members.stream().mapToDouble(Node::getPositionY).min().orElse(0);
            double maxX = members.stream().mapToDouble(Node::getPositionX).max().orElse(0) + NODE_W;
            double maxY = members.stream().mapToDouble(Node::getPositionY).max().orElse(0) + NODE_H;
            double x = minX - BOX_PAD;
            double y = minY - BOX_TOP;
            double w = (maxX - minX) + BOX_PAD * 2;
            double h = (maxY - minY) + BOX_TOP + BOX_BOT;
            out.add(new GeneratedDepartment(e.getKey(), idName.getOrDefault(e.getKey(), "部门"),
                x, y, w, h, members.stream().map(Node::getId).toList()));
        }
        return out;
    }

    /** 解析连线端点：ref → 新 id；已存在 id；最后按节点名解析。 */
    private String resolveId(String token, Map<String, String> refToId) {
        if (token == null || token.isBlank()) return null;
        if (refToId.containsKey(token)) return refToId.get(token);
        if (nodeRepo.existsById(token)) return token;
        return nodeRepo.findByName(token).map(Node::getId).orElse(null);
    }

    /** 为部门名解析（或复用现有）部门 id，保证同名部门的节点归到同一组。 */
    private String deptIdForName(String name, Map<String, String> cache) {
        if (name == null || name.isBlank()) return null;
        if (cache.containsKey(name)) return cache.get(name);
        String id = nodeRepo.findAll().stream()
            .filter(n -> name.equals(n.getDepartmentName()) && n.getDepartmentId() != null && !n.getDepartmentId().isBlank())
            .map(Node::getDepartmentId).findFirst().orElse("dept-" + UUID.randomUUID());
        cache.put(name, id);
        return id;
    }

    private String buildSnapshot() {
        List<Node> nodes = nodeRepo.findAll();
        List<Edge> edges = edgeRepo.findAll();
        Map<String, String> nm = new HashMap<>();
        for (Node n : nodes) nm.put(n.getId(), n.getName());

        ObjectNode root = mapper.createObjectNode();
        ArrayNode na = root.putArray("nodes");
        for (Node n : nodes) {
            ObjectNode o = na.addObject();
            o.put("id", n.getId());
            o.put("name", n.getName());
            o.put("type", n.getType().name());
            o.put("department", n.getDepartmentName() == null ? "" : n.getDepartmentName());
            o.put("x", n.getPositionX());
            o.put("y", n.getPositionY());
        }
        ArrayNode ea = root.putArray("edges");
        for (Edge e : edges) {
            ObjectNode o = ea.addObject();
            o.put("source", e.getSourceNodeId());
            o.put("sourceName", nm.getOrDefault(e.getSourceNodeId(), ""));
            o.put("target", e.getTargetNodeId());
            o.put("targetName", nm.getOrDefault(e.getTargetNodeId(), ""));
        }
        Map<String, List<String>> dept = new LinkedHashMap<>();
        Map<String, String> dn = new HashMap<>();
        for (Node n : nodes) {
            String did = n.getDepartmentId();
            if (did == null || did.isBlank()) continue;
            dept.computeIfAbsent(did, k -> new ArrayList<>()).add(n.getName());
            if (n.getDepartmentName() != null) dn.putIfAbsent(did, n.getDepartmentName());
        }
        ArrayNode da = root.putArray("departments");
        for (Map.Entry<String, List<String>> en : dept.entrySet()) {
            ObjectNode o = da.addObject();
            o.put("id", en.getKey());
            o.put("name", dn.getOrDefault(en.getKey(), ""));
            ArrayNode mem = o.putArray("members");
            en.getValue().forEach(mem::add);
        }
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception ex) {
            return root.toString();
        }
    }

    private String buildSystemPrompt(GenerationConstraints constraints) {
        String prompt = """
            你是企业组织画布的“结构规划器”。用户会给你【当前画布】(JSON) 和一条【用户指令】，
            你要把指令转成一份**操作清单**，用于在画布上新建/删除/连线/调整节点与部门。
            你必须优先理解用户提示词和当前画布，自己判断应该生成什么结构；不要套用固定部门模板。
            可参考部门/岗位预设只能作为命名灵感，不能覆盖用户明确约束。
            只做指令明确要求或为了满足指令必要的改动；能复用现有节点就不要重建。

            必须只输出一个 JSON 对象（不要 markdown 围栏、不要解释），结构：
            注意：这是严格 JSON，不能写 // 或 /* */ 注释，不能有尾随逗号。
            {
              "summary": "一句话说明本次结构调整",
              "operations": [ ... ],
              "warnings": [ "可选：无法满足的部分" ]
            }

            每个 operation 是如下之一（引用已存在节点用画布里的真实 id；新建节点用唯一的 ref 字符串占位，
            之后的 create_edge 可用该 ref 作为端点）：
            - 新建节点:   {"type":"create_node","ref":"gm","name":"总经理","nodeType":"AI"|"HUMAN","prompt":"完整节点职责文本","department":null或"部门名","x":700,"y":40}
            - 删除节点:   {"type":"delete_node","nodeId":"<id>"}
            - 调整节点:   {"type":"update_node","nodeId":"<id>","name":"新名(可选)","department":null或""(移出)或"部门名","x":0,"y":0}
            - 新建部门:   {"type":"create_department","ref":"dept1","name":"研发部","roles":["架构设计 AI","前端实现 AI"]}   // roles 应由你根据提示词确定
            - 删除部门:   {"type":"delete_department","department":"运维部","deleteNodes":true}        // deleteNodes=true 连同部门内节点一起删除
            - 新增连线:   {"type":"create_edge","source":"<id或ref>","target":"<id或ref>"}
            - 断开连线:   {"type":"delete_edge","source":"<id>","target":"<id>"}

            规则：
            1) source/target 的方向表示信息流向（A→B 表示 A 指向 B）。
            2) 坐标用画布坐标(像素)；新建顶层节点(无部门)请放在现有部门右侧/上方的空白处，department 设为 null。
            3) “部门负责人/AI 负责人”通常指该部门里的协调 AI（与多名同部门 AI 相连、或部门内第一个 AI）。
            4) 不要臆造不存在的 id；删除/连接已存在节点时必须用画布快照里的真实 id。
            5) 如果用户要求“只有一个真人节点”，不要为每个部门创建真人负责人；应只创建/保留一个 HUMAN，并让它只连接指定入口 AI。
            6) 如果用户要求“总经理是唯一入口”，应创建/复用“总经理”AI，并让真人只连总经理，总经理再连后续部门或关键 AI。
            7) 如果用户限制“每部门不超过 N 个 AI”，每个 create_department.roles 数量不得超过 N；也可以用 create_node 自行创建更精确的角色。
            8) 如果当前画布为空，你需要生成完整可运行结构；如果当前画布已有冲突结构，你需要删除或调整冲突节点/连线。
            9) 对复杂组织结构，优先显式输出 create_node + create_edge，以完整表达你判断出的职责和信息流；不要依赖 roleCount 自动补齐。
            10) “每部门不超过 N 个 AI”的口径只计算部门内 AI 节点；真人节点和总经理不要放进任何部门。
            11) 小型 MVP 不要把一个职责拆成过多 AI。若用户要求精简，请优先合并角色，而不是增加节点。
            12) 每个 create_node 的 prompt 必须直接填写前端可编辑的完整职责文本，不得输出 [PRESET:...] 标记或依赖隐藏职业模板。
                prompt 必须依次包含“核心目标：”“主要职责：”“工作边界：”“交付要求：”“协作与升级：”五个标题；
                主要职责、工作边界和交付要求分别使用编号条目，内容必须针对该岗位，不能只写通用口号。
            13) 总经理/项目经理/部门经理/协调员是管理岗：主要写目标、计划、WBS、任务分派、状态、风险、验收和汇总文档；不要让管理岗亲自完成所有产品、代码、测试、文档工作。
            14) 默认工作流是先执行、先交付、事后按反馈迭代；不要把审查/审批设计成所有任务的第一步或前置卡点。
            15) 复杂任务要支持并行：总经理/项目经理应连接多个部门负责人或关键专业 AI；部门负责人应连接部门内多个专业 AI。不要生成只有一条长链的串行结构。
            16) 给部门负责人派任务时，prompt 或消息流要要求负责人继续把任务并行分给部门内专业 AI，并负责整合和验收交付结果；验收必须依据明确标准，不得假设默认通过。
            17) 执行岗要有明确专业边界，例如产品经理写 PRD、架构师写技术设计、前端/后端写对应代码、测试写用例和验证报告、文档工程师写交付说明。
            18) 审查/测试岗只在明确分配审查/测试或高风险时启动；它们必须实际读取产物、运行可用检查并输出报告或修复建议。
            19) 生成 AI 岗位时优先使用 create_node，为每个节点填写完整 prompt，并通过 department 字段形成部门；
                create_department 只用于简单批量岗位，缺少 prompt 时后端会按岗位名称生成标准职责文本。

            可参考的常见部门与岗位预设（用于 create_department / 起名）：
            """ + planner.presetCatalogText();
        if (!constraints.addOnly()) return prompt;
        return prompt + """

            【本次为增量添加模式】
            1) 只能输出 create_node、create_department 和必要的 create_edge。
            2) 不得删除、修改或移动任何已有节点、部门和连线。
            3) 添加到已有部门时优先使用 create_node，并填写现有部门名称；不要重复创建同名部门。
            4) 当前已存在的同名或同职责节点必须复用，不得通过改名方式制造副本。
            5) 新节点坐标仅作建议，后端会依据目标部门的空闲位置做确定性放置。
            """;
    }

    private String buildConstraintReviewPrompt(GenerationConstraints constraints) {
        String maxRule = constraints.maxAiPerDepartment() == null
            ? "用户没有明确每部门 AI 上限；仍应保持小型 MVP 精简。"
            : "硬约束：每个部门最多 " + constraints.maxAiPerDepartment() + " 个 AI。";
        String humanRule = constraints.singleHuman()
            ? "硬约束：最终只能有 1 个 HUMAN 节点，不能为每个部门创建真人负责人。"
            : "用户没有明确唯一真人约束。";
        String managerRule = constraints.managerEntry()
            ? "硬约束：总经理 AI 是唯一入口；真人只连接总经理；后续任务分发必须从总经理发出。"
            : "用户没有明确总经理唯一入口约束。";
        String addOnlyRule = constraints.addOnly()
            ? "硬约束：本次是增量添加，只能保留 create_node、create_department 和必要的 create_edge；不得输出删除、修改或移动已有结构的操作。"
            : "本次允许按用户明确指令修改现有结构。";
        return """
            你是“约束审查 AI”。你不是重新设计者，只负责审查并修订上一版画布操作清单是否满足用户硬约束。

            %s
            %s
            %s
            %s

            审查规则：
            1. 必须输出完整 JSON 对象，结构仍然是 {"summary":"","operations":[],"warnings":[]}。
            2. operations 必须是修订后的完整操作清单，不能只输出差异。
            3. 如果 create_department.roles 超过上限，直接裁剪/合并为不超过上限的关键角色。
            4. 如果方案创建了多个 HUMAN，删除多余 HUMAN 或改成 AI；最终只保留一个真人入口。
            5. 如果总经理是唯一入口，所有 HUMAN 只能通过 create_edge 指向总经理，不得直接连接其他 AI。
            6. 如果总经理是唯一入口，总经理必须连接多个部门负责人或关键专业 AI，形成并行扇出；不能只保留一条长链。
            7. 总经理和真人入口不要放进任何 department；部门内只放负责执行的 AI。
            8. 不要增加无关部门；小型 MVP 优先合并职责，不要扩张节点数。
            9. 如果当前画布已有冲突节点或冲突连线，必须在 operations 中删除或调整。

            可用 operation 类型与上一版一致。不要 markdown，不要解释。
            """.formatted(maxRule, humanRule, managerRule, addOnlyRule);
    }

    private String buildLayoutReviewPrompt() {
        return """
            你是“布局审查 AI”。你不是业务重新设计者，只负责检查上一版画布操作清单的坐标和部门排布。

            目标：
            1. 保持上一版业务结构和角色不变。
            2. 修正 create_node / update_node 的 x、y，使部门和顶层入口不会重叠。
            3. 顶层入口节点放在上方：真人在左，总经理在右。
            4. 部门从下方开始排布，最多两列；同一部门内节点最多三列。
            5. 同一部门节点应靠近排列；不同部门之间至少留出明显间距。
            6. 如果上一版没有坐标或坐标明显重叠，必须给出新的坐标。

            输出要求：
            1. 必须输出完整 JSON 对象，结构仍然是 {"summary":"","operations":[],"warnings":[]}。
            2. operations 必须是修订后的完整操作清单，不能只输出坐标差异。
            3. 不要新增无关节点，不要删除合理节点，不要改业务职责。
            4. 不要 markdown，不要解释。
            """;
    }

    // ── JSON 读取与小工具 ──

    private CanvasOp fromNode(JsonNode on) {
        Boolean delNodes = on.has("deleteNodes") && !on.get("deleteNodes").isNull()
            ? on.get("deleteNodes").asBoolean(true) : null;
        String dept = on.has("department") ? optText(on, "department") : null;
        return new CanvasOp(
            textOf(on, "type", ""), textOf(on, "kind", ""), textOf(on, "label", ""),
            optText(on, "ref"), optText(on, "nodeId"), optText(on, "name"), optText(on, "nodeType"),
            optText(on, "prompt"), dept, delNodes, intOf(on, "roleCount"), strListOf(on, "roles"),
            optText(on, "source"), optText(on, "target"), dblOf(on, "x"), dblOf(on, "y"));
    }

    private JsonNode parseJson(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl >= 0) s = s.substring(nl + 1);
            if (s.endsWith("```")) s = s.substring(0, s.length() - 3);
            s = s.trim();
        }
        int a = s.indexOf('{'), b = s.lastIndexOf('}');
        if (a >= 0 && b > a) s = s.substring(a, b + 1);
        try {
            return mapper.reader()
                .with(JsonParser.Feature.ALLOW_COMMENTS)
                .with(JsonReadFeature.ALLOW_TRAILING_COMMA.mappedFeature())
                .readTree(s);
        } catch (Exception e) {
            throw new RuntimeException("AI 返回的方案不是有效 JSON：" + e.getMessage());
        }
    }

    private String resolveExistingId(String token, Map<String, Node> byId, Map<String, Node> byName) {
        if (token == null || token.isBlank()) return null;
        if (byId.containsKey(token)) return token;
        Node n = byName.get(token);
        return n != null ? n.getId() : null;
    }

    private boolean isKnownToken(String token, Map<String, Node> byId, Map<String, Node> byName, Set<String> refs) {
        return byId.containsKey(token) || byName.containsKey(token) || refs.contains(token);
    }

    private String tokenLabel(String token, Map<String, Node> byId, Map<String, Node> byName) {
        if (byId.containsKey(token)) return byId.get(token).getName();
        return token;
    }

    private static String typeCn(Node n) {
        return n.getType() == NodeType.HUMAN ? "真人" : "AI";
    }

    private static String textOf(JsonNode n, String f, String def) {
        JsonNode v = n.get(f);
        return v == null || v.isNull() ? def : v.asText();
    }

    private static String optText(JsonNode n, String f) {
        JsonNode v = n.get(f);
        if (v == null || v.isNull()) return null;
        String s = v.asText();
        return s.isBlank() ? null : s;
    }

    private static Double dblOf(JsonNode n, String f) {
        JsonNode v = n.get(f);
        if (v == null || v.isNull()) return null;
        if (v.isNumber()) return v.asDouble();
        try { return Double.parseDouble(v.asText()); } catch (Exception e) { return null; }
    }

    private static Integer intOf(JsonNode n, String f) {
        JsonNode v = n.get(f);
        if (v == null || v.isNull()) return null;
        if (v.isNumber()) return v.asInt();
        try { return Integer.parseInt(v.asText()); } catch (Exception e) { return null; }
    }

    private static boolean boolOf(JsonNode n, String f, boolean def) {
        JsonNode v = n.get(f);
        return v == null || v.isNull() ? def : v.asBoolean(def);
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) return true;
        }
        return false;
    }

    private static List<String> strListOf(JsonNode n, String f) {
        JsonNode v = n.get(f);
        if (v == null || !v.isArray()) return null;
        List<String> l = new ArrayList<>();
        v.forEach(x -> { if (!x.isNull()) l.add(x.asText()); });
        return l.isEmpty() ? null : l;
    }

    private static String firstNonBlank(String... xs) {
        for (String x : xs) if (x != null && !x.isBlank()) return x;
        return "";
    }

    private String orGen(JsonNode on, String gen) {
        String l = optText(on, "label");
        return l != null ? l : gen;
    }
}
