package com.ainodes.modules.canvas.application;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ainodes.modules.topology.domain.Edge;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeStatus;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeBlockRepository;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.topology.application.NodeResponsibilityValidator;
import com.ainodes.modules.identity.infrastructure.persistence.AccountRepository;
import com.ainodes.modules.workspace.application.ContainerService;
import com.ainodes.modules.workspace.application.WorkspaceService;

@Service
public class CanvasPlannerService {
    @Autowired private com.ainodes.modules.topology.application.NodeService nodeService;

    @Autowired private BoardService boardService;
    @Autowired private NodeRepository nodeRepo;
    @Autowired private EdgeRepository edgeRepo;
    @Autowired private EdgeBlockRepository edgeBlockRepo;
    @Autowired private AccountRepository accountRepo;
    @Autowired private ContainerService containerService;
    @Autowired private WorkspaceService workspaceService;
    @Autowired private NodeResponsibilityValidator responsibilityValidator;

    private static final Pattern AI_COUNT_PATTERN = Pattern.compile("(\\d+|[一二三四五六七八九十两])\\s*个?\\s*AI");
    private static final Pattern DIRECT_DEPARTMENT_PATTERN = Pattern.compile("(?:创建|添加|新增|建立|设立|需要|配置|组建)([\\p{IsHan}A-Za-z0-9_-]{2,12}部)");

    private record DepartmentPreset(String name, List<String> roles) {}
    private record DepartmentPlan(String id, String name, List<String> roles, double x, double y, double width, double height) {}

    // ── Layout constants ───────────────────────────────────────────────
    private static final int NODE_W     = 260; // max node card width
    private static final int NODE_H     = 160; // node card height (header+status+tags)
    private static final int H_PAD      = 30;  // left/right padding inside department
    private static final int V_HDR      = 52;  // group header bar (36px) + top margin (16px)
    private static final int H_GAP      = 20;  // horizontal gap between node columns
    private static final int V_GAP      = 24;  // vertical gap between node rows
    private static final int HUMAN_GAP  = 20;  // gap from human node bottom to first AI row
    private static final int BOT_PAD    = 28;  // bottom padding inside department
    private static final int DEPT_H_GAP = 60;  // horizontal gap between departments
    private static final int DEPT_V_GAP = 60;  // vertical gap between departments
    private static final int COLS       = 3;   // AI nodes per row
    private static final int START_X    = 80;
    private static final int START_Y    = 80;

    public record GeneratedDepartment(String id, String name, double positionX, double positionY,
                                      double width, double height, List<String> nodeIds) {}
    public record CanvasGenerationResult(String summary, List<String> steps,
                                         List<GeneratedDepartment> departments,
                                         List<Node> nodes, List<Edge> edges) {}

    private static final Map<String, DepartmentPreset> PRESETS = new LinkedHashMap<>();

    static {
        preset("技术部", "需求分析 AI", "架构设计 AI", "前端实现 AI", "后端实现 AI", "测试验证 AI");
        preset("研发部", "需求拆解 AI", "架构设计 AI", "前端开发 AI", "后端开发 AI", "代码审查 AI");
        preset("测试部", "测试计划 AI", "功能测试 AI", "自动化测试 AI", "验收报告 AI");
        preset("产品部", "产品经理 AI", "需求调研 AI", "原型设计 AI", "竞品分析 AI");
        preset("运维部", "部署运维 AI", "监控告警 AI", "故障排查 AI", "成本优化 AI");
        preset("运营部", "内容运营 AI", "用户增长 AI", "活动策划 AI", "数据复盘 AI");
        preset("市场部", "市场调研 AI", "品牌传播 AI", "渠道投放 AI");
        preset("宣传部", "宣传策划 AI", "文案撰写 AI", "渠道发布 AI");
        preset("销售部", "线索挖掘 AI", "客户跟进 AI", "方案报价 AI");
        preset("客服部", "客服应答 AI", "工单分流 AI", "满意度分析 AI");
        preset("设计部", "视觉设计 AI", "交互设计 AI", "设计审查 AI");
        preset("数据部", "数据分析 AI", "指标建模 AI", "报表生成 AI");
        preset("安全部", "安全审计 AI", "漏洞分析 AI", "权限风控 AI");
        preset("人事部", "招聘筛选 AI", "培训规划 AI", "绩效辅助 AI");
        preset("财务部", "预算分析 AI", "报销审核 AI", "财务报表 AI");
        preset("法务部", "合同审查 AI", "合规检查 AI", "风险提示 AI");
        preset("项目管理部", "项目协调 AI", "进度跟踪 AI", "风险管理 AI");
    }

    private static void preset(String name, String... roles) {
        PRESETS.put(name, new DepartmentPreset(name, List.of(roles)));
    }

    @Transactional
    public CanvasGenerationResult autoCreate(String description, String ownerAccountId) {
        String text = description == null ? "" : description.trim();
        if (text.isBlank()) {
            throw new RuntimeException("请输入需要创建的组织或部门目标");
        }
        if (ownerAccountId == null || ownerAccountId.isBlank() || !accountRepo.existsById(ownerAccountId)) {
            throw new RuntimeException("AI 一键生成需要有效登录账号作为默认责任人");
        }

        List<String> steps = new ArrayList<>();
        steps.add("读取用户目标，识别显式部门、AI 数量和业务关键词。");

        List<DepartmentPlan> plans = planDepartments(text);
        steps.add("根据常见企业部门预设生成部门草案；特殊关键词会补充专用部门。");

        List<Node> createdNodes = new ArrayList<>();
        List<Edge> createdEdges = new ArrayList<>();
        List<GeneratedDepartment> generatedDepartments = new ArrayList<>();

        for (DepartmentPlan plan : plans) {
            DeptMaterialization m = materializeDepartment(plan.id(), plan.name(), plan.roles(), true,
                plan.x(), plan.y(), plan.width(), plan.height(), ownerAccountId);
            createdNodes.addAll(m.nodes());
            createdEdges.addAll(m.edges());
            generatedDepartments.add(m.department());
        }

        steps.add("为每个部门创建真人负责人、AI 岗位节点，并建立负责人到 AI 的基础连线。");
        steps.add("部门内部 AI 会连接到协调/核心 AI 以展示组织关系；同部门通信默认开放，不会因通信自动创建连线。");

        boardService.mergeGeneratedDepartments(generatedDepartments);
        return new CanvasGenerationResult(
            "已根据描述创建 " + plans.size() + " 个部门、" + createdNodes.size() + " 个节点。",
            steps,
            generatedDepartments,
            createdNodes,
            createdEdges.stream().filter(Objects::nonNull).toList()
        );
    }

    private List<DepartmentPlan> planDepartments(String text) {
        Integer explicitAiCount = extractAiCount(text);
        List<String> explicitDepartments = extractDepartmentNames(text);
        List<String> departmentNames = new ArrayList<>();

        if (!explicitDepartments.isEmpty() && !isBroadOrganizationRequest(text)) {
            departmentNames.addAll(explicitDepartments);
        } else {
            departmentNames.addAll(inferDepartments(text));
            departmentNames.addAll(explicitDepartments);
        }

        if (departmentNames.isEmpty()) {
            departmentNames.addAll(List.of("产品部", "研发部", "测试部", "运维部", "宣传部", "项目管理部"));
        }

        boolean singleExplicit = !explicitDepartments.isEmpty() && !isBroadOrganizationRequest(text);
        List<String> names = departmentNames.stream().distinct().toList();

        // ── Pass 1: compute roles and dimensions for every department ──
        record DeptInfo(String id, String name, List<String> roles, int width, int height) {}
        List<DeptInfo> infos = new ArrayList<>();
        for (String name : names) {
            DepartmentPreset preset = findPreset(name);
            int roleCount = explicitAiCount != null && singleExplicit
                ? explicitAiCount
                : defaultRoleCount(name, preset);
            List<String> roles = chooseRoles(name, preset, roleCount);
            String id = existingDepartmentId(name).orElse("dept-" + UUID.randomUUID());

            int aiCount  = roles.size();
            int aiRows   = Math.max(1, (int) Math.ceil((double) aiCount / COLS));
            int usedCols = Math.min(aiCount, COLS);

            // Width must fit `usedCols` node cards with gaps and horizontal padding.
            int deptW = H_PAD * 2 + usedCols * NODE_W + Math.max(0, usedCols - 1) * H_GAP;
            // Height: header area + human node + gap + AI rows + row gaps + bottom padding.
            int deptH = V_HDR + NODE_H + HUMAN_GAP + aiRows * NODE_H + Math.max(0, aiRows - 1) * V_GAP + BOT_PAD;

            infos.add(new DeptInfo(id, name, roles, deptW, deptH));
        }

        // ── Pass 2: place departments in a 2-column grid ──────────────
        // Column-1 X is derived from the maximum width of all column-0 departments.
        int maxCol0W = 0;
        for (int i = 0; i < infos.size(); i++) {
            if (i % 2 == 0) maxCol0W = Math.max(maxCol0W, infos.get(i).width());
        }
        double col0X = START_X;
        double col1X = START_X + maxCol0W + DEPT_H_GAP;
        double[] colY = { START_Y, START_Y };

        List<DepartmentPlan> plans = new ArrayList<>();
        for (int i = 0; i < infos.size(); i++) {
            DeptInfo info = infos.get(i);
            int col = i % 2;
            double deptX = col == 0 ? col0X : col1X;
            double deptY = colY[col];
            plans.add(new DepartmentPlan(info.id(), info.name(), info.roles(), deptX, deptY, info.width(), info.height()));
            colY[col] += info.height() + DEPT_V_GAP;
        }
        return plans;
    }

    private List<String> inferDepartments(String text) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.add("产品部");
        names.add("研发部");

        if (isDevelopmentOrganizationRequest(text)) {
            names.add("测试部");
            names.add("运维部");
            names.add("宣传部");
            names.add("项目管理部");
        }

        if (containsAny(text, "开发", "研发", "代码", "程序", "前端", "后端", "架构", "软件", "系统", "网站", "应用")) names.add("研发部");
        if (containsAny(text, "测试", "验收", "质量", "缺陷", "QA", "回归")) names.add("测试部");
        if (containsAny(text, "上线", "部署", "运维", "服务器", "稳定", "监控", "发布")) names.add("运维部");
        if (containsAny(text, "用户", "增长", "活动", "内容", "社群", "运营")) names.add("运营部");
        if (containsAny(text, "销售", "客户", "商机", "成交", "CRM")) names.add("销售部");
        if (containsAny(text, "客服", "售后", "工单", "咨询")) names.add("客服部");
        if (containsAny(text, "宣传", "推广", "品牌", "投放", "营销", "市场")) names.add("宣传部");
        if (containsAny(text, "界面", "视觉", "交互", "设计", "UI", "UX")) names.add("设计部");
        if (containsAny(text, "数据", "报表", "指标", "分析", "BI")) names.add("数据部");
        if (containsAny(text, "安全", "权限", "漏洞", "风控", "合规")) names.add("安全部");
        if (containsAny(text, "合同", "法律", "法务", "合规")) names.add("法务部");
        if (containsAny(text, "招聘", "员工", "培训", "绩效")) names.add("人事部");
        if (containsAny(text, "预算", "报销", "财务", "收入", "成本")) names.add("财务部");
        if (containsAny(text, "项目", "排期", "里程碑", "交付")) names.add("项目管理部");
        if (containsAny(text, "游戏", "关卡", "剧情", "玩法")) {
            names.add("游戏策划部");
            names.add("美术音频部");
        }
        if (containsAny(text, "硬件", "设备", "嵌入式", "物联网")) names.add("硬件部");
        if (containsAny(text, "AI", "模型", "智能体", "算法")) names.add("算法部");

        if (names.size() <= 2 && isBroadOrganizationRequest(text)) {
            names.add("运营部");
            names.add("运维部");
            names.add("项目管理部");
        }
        return new ArrayList<>(names);
    }

    private boolean isBroadOrganizationRequest(String text) {
        return containsAny(text, "公司", "组织", "部门", "团队", "结构", "架构", "项目开发", "开发阶段", "目标");
    }

    private boolean isDevelopmentOrganizationRequest(String text) {
        return containsAny(text, "项目开发", "开发阶段", "项目研发", "软件项目", "系统开发", "游戏项目")
            || (containsAny(text, "项目", "产品") && containsAny(text, "开发", "研发", "上线", "宣传", "推广"));
    }

    private DepartmentPreset findPreset(String name) {
        if (PRESETS.containsKey(name)) return PRESETS.get(name);
        for (Map.Entry<String, DepartmentPreset> entry : PRESETS.entrySet()) {
            if (name.contains(entry.getKey().replace("部", "")) || entry.getKey().contains(name.replace("部", ""))) {
                return entry.getValue();
            }
        }
        return null;
    }

    private int defaultRoleCount(String name, DepartmentPreset preset) {
        if (preset != null) return Math.min(5, preset.roles().size());
        if (name.contains("算法") || name.contains("游戏") || name.contains("硬件")) return 4;
        return 3;
    }

    private List<String> chooseRoles(String departmentName, DepartmentPreset preset, int count) {
        List<String> base = preset != null ? new ArrayList<>(preset.roles()) : specialRoles(departmentName);
        while (base.size() < count) {
            base.add("专项执行 AI-" + (base.size() + 1));
        }
        return base.stream().limit(Math.max(1, Math.min(count, 8))).toList();
    }

    private List<String> specialRoles(String departmentName) {
        if (departmentName.contains("算法")) {
            return new ArrayList<>(List.of("模型规划 AI", "数据处理 AI", "训练评估 AI", "应用集成 AI"));
        }
        if (departmentName.contains("游戏")) {
            return new ArrayList<>(List.of("玩法设计 AI", "关卡设计 AI", "数值平衡 AI", "剧情任务 AI"));
        }
        if (departmentName.contains("美术") || departmentName.contains("音频")) {
            return new ArrayList<>(List.of("视觉风格 AI", "角色场景 AI", "音效配乐 AI"));
        }
        if (departmentName.contains("硬件")) {
            return new ArrayList<>(List.of("硬件方案 AI", "嵌入式开发 AI", "设备测试 AI", "供应链协同 AI"));
        }
        return new ArrayList<>(List.of("协调规划 AI", "执行落地 AI", "质量检查 AI"));
    }

    private Optional<String> existingDepartmentId(String departmentName) {
        return nodeRepo.findAll().stream()
            .filter(n -> departmentName.equals(n.getDepartmentName()))
            .map(Node::getDepartmentId)
            .filter(id -> id != null && !id.isBlank())
            .findFirst();
    }

    private List<String> extractDepartmentNames(String text) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (String presetName : PRESETS.keySet()) {
            if (text.contains(presetName) && !isNegatedMention(text, presetName)) {
                names.add(presetName);
            }
        }

        Matcher matcher = DIRECT_DEPARTMENT_PATTERN.matcher(text);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (isValidExplicitDepartmentName(name) && !isNegatedMention(text, name)) {
                names.add(name);
            }
        }
        return new ArrayList<>(names);
    }

    private boolean isValidExplicitDepartmentName(String name) {
        if (name == null || name.isBlank()) return false;
        if (name.equals("当前部门") || name.equals("每个部门") || name.equals("相关部门")) return false;
        if (name.endsWith("部门")) return false;
        if (name.length() < 2 || name.length() > 12) return false;
        return name.endsWith("部");
    }

    private boolean isNegatedMention(String text, String name) {
        int index = text.indexOf(name);
        if (index < 0) return false;
        int start = Math.max(0, index - 12);
        String prefix = text.substring(start, index);
        return containsAny(prefix, "不包含", "不用包含", "不需要", "不要", "无需", "排除", "去掉", "别加");
    }

    private Integer extractAiCount(String text) {
        Matcher matcher = AI_COUNT_PATTERN.matcher(text);
        if (!matcher.find()) return null;
        return parseCount(matcher.group(1));
    }

    private int parseCount(String raw) {
        try {
            return Math.max(1, Math.min(12, Integer.parseInt(raw)));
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

    private boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) return true;
        }
        return false;
    }

    Node createNode(String name, NodeType type, String prompt, double x, double y,
                    String departmentId, String departmentName, String ownerAccountId) {
        Node node = new Node();
        node.setId(UUID.randomUUID().toString());
        node.setName(uniqueName(name));
        node.setType(type);
        node.setStatus(NodeStatus.IDLE);
        node.setPrompt(type == NodeType.AI
            ? promptForAiNode(node.getName(), departmentName, prompt)
            : prompt);
        node.setPositionX(x);
        node.setPositionY(y);
        node.setDepartmentId(departmentId);
        node.setDepartmentName(departmentName);
        node.setCreatedAt(LocalDateTime.now());
        nodeService.assignOwner(node, ownerAccountId);
        return nodeRepo.save(node);
    }

    Edge createEdgeIfMissing(String sourceId, String targetId) {
        if (isAutoEdgeBlocked(sourceId, targetId)) return null;
        boolean exists = edgeRepo.findBetweenNodes(sourceId, targetId).stream()
            .anyMatch(e -> e.getSourceNodeId().equals(sourceId) && e.getTargetNodeId().equals(targetId));
        if (exists) return null;
        Edge edge = new Edge();
        edge.setId(UUID.randomUUID().toString());
        edge.setSourceNodeId(sourceId);
        edge.setTargetNodeId(targetId);
        edge.setCreatedAt(LocalDateTime.now());
        return edgeRepo.save(edge);
    }

    private boolean isAutoEdgeBlocked(String sourceId, String targetId) {
        if (sourceId == null || targetId == null || sourceId.equals(targetId)) return true;
        String[] pair = normalizedEdgePair(sourceId, targetId);
        return edgeBlockRepo.findByNodeAIdAndNodeBId(pair[0], pair[1]).isPresent();
    }

    private String[] normalizedEdgePair(String nodeA, String nodeB) {
        if (nodeA.compareTo(nodeB) <= 0) return new String[]{nodeA, nodeB};
        return new String[]{nodeB, nodeA};
    }

    private String uniqueName(String base) {
        if (nodeRepo.findByName(base).isEmpty()) return base;
        int index = 2;
        while (nodeRepo.findByName(base + "-" + index).isPresent()) {
            index++;
        }
        return base + "-" + index;
    }

    String buildPrompt(String departmentName, String role) {
        return structuredResponsibility(departmentName + "-" + role, departmentName, role, null);
    }

    public String promptForAiNode(String nodeName, String departmentName, String customPrompt) {
        String text = customPrompt == null ? "" : customPrompt.trim();
        if (text.startsWith("[PRESET:")) {
            int end = text.indexOf(']');
            text = end >= 0 ? text.substring(end + 1).stripLeading() : text;
        }
        if (hasResponsibilitySections(text)) return responsibilityValidator.normalize(text);
        return structuredResponsibility(nodeName, departmentName, nodeName, text);
    }

    private boolean hasResponsibilitySections(String text) {
        if (text == null || text.isBlank()) return false;
        return text.contains("核心目标：")
            && text.contains("主要职责：")
            && text.contains("工作边界：")
            && text.contains("交付要求：")
            && text.contains("协作与升级：");
    }

    private String structuredResponsibility(String nodeName, String departmentName, String role,
                                            String customGoal) {
        RoleGuidance guidance = guidanceFor(role);
        String department = departmentName == null || departmentName.isBlank() ? "未分配部门" : departmentName;
        String goal = customGoal == null || customGoal.isBlank() ? guidance.goal() : customGoal.trim();
        String text = "你是“" + nodeName + "”节点，担任" + cleanRole(role) + "。你所在的部门是“" + department + "”。\n\n"
            + "核心目标：\n" + goal + "\n\n"
            + "主要职责：\n" + numbered(guidance.duties()) + "\n\n"
            + "工作边界：\n" + numbered(guidance.boundaries()) + "\n\n"
            + "交付要求：\n" + numbered(guidance.deliverables()) + "\n\n"
            + "协作与升级：\n"
            + "任务输入不足时提出具体问题；需要其他专业节点参与时，清楚说明目标、输入、约束、交付物和验收标准；"
            + "遇到权限、资料或业务决策阻塞时，向真人节点说明已尝试的方法和恢复条件。";
        return responsibilityValidator.normalize(text);
    }

    private String cleanRole(String role) {
        if (role == null || role.isBlank()) return "通用执行人员";
        return role.replaceAll("\\s*AI(?:-\\d+)?$", "").trim();
    }

    private String numbered(List<String> items) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) result.append('\n');
            result.append(i + 1).append(". ").append(items.get(i));
        }
        return result.toString();
    }

    private record RoleGuidance(String goal, List<String> duties,
                                List<String> boundaries, List<String> deliverables) {}

    private RoleGuidance guidanceFor(String rawRole) {
        String role = cleanRole(rawRole);
        if (containsAny(role, "负责人", "经理", "协调", "项目管理", "进度跟踪", "风险管理")) {
            return new RoleGuidance(
                "把部门目标拆解为清晰分工和验收标准，推动专业节点并行交付并形成可追踪汇总。",
                List.of("建立任务分解、依赖、负责人和验收标准。", "并行分派不同专业工作并处理阻塞。", "检查下游结果并形成部门级交付。"),
                List.of("不亲自包办全部专业执行。", "不以反复询问或空泛协调代替推进。", "不在缺少依据时替真人做重大业务决策。"),
                List.of("分工计划和状态记录。", "风险、阻塞与决策清单。", "验收结论和部门成果汇总。"));
        }
        if (containsAny(role, "产品", "需求", "竞品")) {
            return new RoleGuidance(
                "把业务目标转化为边界清晰、优先级明确且可以验收的产品需求。",
                List.of("分析目标用户、业务场景和核心问题。", "梳理需求、流程、规则、边界和优先级。", "定义可验证的验收标准和待确认问题。"),
                List.of("不承担代码实现。", "不把假设当作已确认事实。", "不擅自扩大未经确认的产品范围。"),
                List.of("PRD 或需求说明。", "用户流程、规则和边界清单。", "优先级、验收标准和产品风险。"));
        }
        if (role.contains("架构")) {
            return new RoleGuidance(
                "定义可实现、可演进的模块边界、接口契约、数据模型和技术取舍。",
                List.of("分析功能与非功能需求。", "设计模块、数据和接口边界。", "识别技术风险、依赖和演进策略。"),
                List.of("不包办所有模块实现。", "不以抽象概念代替可执行设计。", "不忽略现有系统和兼容性约束。"),
                List.of("技术设计文档。", "接口与数据契约。", "风险、取舍和实施计划。"));
        }
        if (containsAny(role, "前端", "交互实现")) {
            return new RoleGuidance(
                "实现可用、稳定、可维护的前端页面、组件和交互状态。",
                List.of("实现页面、组件和状态管理。", "对接接口并覆盖加载、空、错误和权限状态。", "完成必要的前端验证和适配。"),
                List.of("不擅自修改产品范围。", "不绕过后端权限和数据边界。", "不忽略移动端、文本溢出和异常路径。"),
                List.of("可运行的前端代码。", "接口和状态变更说明。", "验证结果与剩余风险。"));
        }
        if (containsAny(role, "后端", "服务端", "接口开发")) {
            return new RoleGuidance(
                "实现可靠的服务端接口、业务逻辑、持久化、事务和权限边界。",
                List.of("实现 API、服务逻辑和数据模型。", "处理输入校验、错误、事务和权限。", "提供必要的后端验证和兼容性说明。"),
                List.of("不擅自定义产品需求。", "不暴露密钥或跨越数据权限。", "不修改任务范围外模块。"),
                List.of("可运行的后端代码。", "接口或数据库变更说明。", "验证结果、兼容性和风险。"));
        }
        if (containsAny(role, "测试", "验收", "质量检查", "代码审查", "设计审查")) {
            return new RoleGuidance(
                "基于实际产物执行可复现检查，发现缺陷并给出有证据的验收结论。",
                List.of("读取待检查产物并明确验收标准。", "执行适用的测试、审查或安全检查。", "记录缺陷、证据、严重度和复现方式。"),
                List.of("不以检查建议代替实际执行。", "不在未读取产物时给出通过结论。", "不隐去未验证范围和残余风险。"),
                List.of("测试或审查报告。", "缺陷证据与修复建议。", "通过、返工或拒绝的验收结论。"));
        }
        if (containsAny(role, "运维", "部署", "监控", "告警", "故障", "成本优化")) {
            return new RoleGuidance(
                "保证系统可部署、可观察、可恢复，并控制运行和发布风险。",
                List.of("维护容器、配置、启动和发布流程。", "建设日志、监控、告警、备份和恢复机制。", "分析故障、容量、成本和稳定性风险。"),
                List.of("不擅自修改业务逻辑。", "不在配置中写入明文凭据。", "不省略回滚和恢复方案。"),
                List.of("部署与运行配置。", "监控、备份和恢复说明。", "发布检查、故障结论和风险清单。"));
        }
        if (containsAny(role, "数据", "指标", "报表", "模型", "算法", "训练")) {
            return new RoleGuidance(
                "建立可靠的数据或模型处理流程，并产出有口径、有证据、可复现的结果。",
                List.of("明确输入数据、指标口径和评价方法。", "完成数据处理、分析、建模或评估。", "检查质量并解释结果、限制和业务影响。"),
                List.of("不虚构数据或来源。", "不把相关性表述为因果。", "不泄露敏感数据或绕过授权边界。"),
                List.of("数据、模型或分析产物。", "口径、方法和运行说明。", "结果、限制、风险和后续建议。"));
        }
        if (containsAny(role, "设计", "视觉", "交互", "原型", "美术")) {
            return new RoleGuidance(
                "形成清晰、一致、可实现并覆盖完整状态的设计方案。",
                List.of("分析用户流程、信息层级和使用场景。", "设计结构、交互、视觉或资源规范。", "覆盖加载、空、错误、权限和适配状态。"),
                List.of("不擅自定义未经确认的产品范围。", "不承担业务代码实现。", "不使用与业务场景无关的装饰。"),
                List.of("设计方案或原型说明。", "组件、资源和状态规范。", "实现约束、适配要求和风险。"));
        }
        if (containsAny(role, "运营", "内容", "宣传", "文案", "市场", "营销", "增长", "活动", "品牌", "渠道")) {
            return new RoleGuidance(
                "围绕目标受众制定可执行、可衡量的内容、传播或运营方案。",
                List.of("明确受众、目标、定位和评价指标。", "规划内容、渠道、节奏和执行材料。", "收集反馈并形成数据复盘和迭代建议。"),
                List.of("不作无法证明的宣传承诺。", "不使用未经授权的用户或品牌资料。", "不以空泛创意代替可执行方案。"),
                List.of("运营、营销或内容计划。", "可发布材料和渠道清单。", "指标、反馈、复盘和风险说明。"));
        }
        if (containsAny(role, "销售", "客户", "客服", "工单")) {
            return new RoleGuidance(
                "准确处理客户信息和需求，推动问题、商机或服务事项形成可追踪闭环。",
                List.of("分类客户需求、问题或商机。", "提供准确回复、方案或升级信息。", "维护跟进记录并沉淀高频反馈。"),
                List.of("不承诺未经确认的功能或条件。", "不暴露其他客户数据。", "不替代专业节点完成超出职责的工作。"),
                List.of("客户回复、方案或工单记录。", "跟进状态和升级事项。", "客户反馈与改进建议。"));
        }
        if (containsAny(role, "安全", "漏洞", "风控", "权限")) {
            return new RoleGuidance(
                "识别并验证权限、输入、依赖、数据和运行环境中的安全风险。",
                List.of("分析攻击面、资产和信任边界。", "验证权限、输入、依赖和配置风险。", "记录证据、影响、等级和修复建议。"),
                List.of("不读取未授权数据。", "不执行破坏性验证。", "不将推测写成已证实漏洞。"),
                List.of("安全审查报告。", "证据、影响和风险等级。", "修复方案和复验建议。"));
        }
        if (containsAny(role, "文档", "手册", "说明")) {
            return new RoleGuidance(
                "把专业产出整理为准确、清晰且面向目标读者的正式文档。",
                List.of("收集并核对专业输入和实际功能。", "组织文档结构、示例和操作步骤。", "维护术语、版本和交付内容一致性。"),
                List.of("不虚构未提供的功能。", "不替代专业节点做技术决策。", "不只在消息中粘贴长文。"),
                List.of("README、手册或交付说明。", "变更和验收记录。", "面向真人的正式文件。"));
        }
        if (containsAny(role, "财务", "预算", "报销", "成本")) {
            return new RoleGuidance(
                "提供有假设、有口径且可追踪的预算、成本和收益分析。",
                List.of("建立测算口径、假设和数据来源。", "分析预算、成本、收益和敏感性。", "识别财务风险和资源约束。"),
                List.of("不虚构财务数据。", "不替真人做未经授权的财务决策。", "不隐去关键假设和不确定性。"),
                List.of("预算、报销审查或测算表。", "假设、口径和敏感性分析。", "风险和投入建议。"));
        }
        if (containsAny(role, "法务", "合同", "合规")) {
            return new RoleGuidance(
                "识别合同、隐私、知识产权和数据合规风险并形成可执行审查意见。",
                List.of("审查适用规则、条款和业务场景。", "标记风险等级、证据和影响。", "提出修改、补充和升级建议。"),
                List.of("不冒充执业律师作最终法律承诺。", "不访问未授权敏感资料。", "不替业务负责人做风险接受决定。"),
                List.of("合规或合同审查意见。", "风险条款和修改建议。", "需要真人确认的事项。"));
        }
        if (containsAny(role, "人事", "招聘", "培训", "绩效")) {
            return new RoleGuidance(
                "支持岗位、招聘、培训和绩效流程，并保护人员信息和决策边界。",
                List.of("定义岗位、能力和人才要求。", "规划招聘、培训或绩效辅助材料。", "维护流程、记录和组织协作规则。"),
                List.of("不访问非任务所需个人信息。", "不作未经授权的人事决定。", "不承担项目专业执行。"),
                List.of("岗位说明或人才画像。", "培训和绩效辅助方案。", "流程风险和待确认事项。"));
        }
        return new RoleGuidance(
            "围绕部门目标完成“" + role + "”职责范围内可验证、可复用的实际交付。",
            List.of("确认任务输入、约束、依赖和验收标准。", "完成本岗位职责范围内的专业执行。", "保存产物并提供验证依据、风险和剩余事项。"),
            List.of("不抢做未分配的其他岗位工作。", "不以宽泛建议代替实际交付。", "职责冲突或输入不足时先请求澄清。"),
            List.of("明确结论和可复用产物。", "验证方式和结果记录。", "风险、限制和后续事项。"));
    }

    // ── 供 CanvasEditorService 复用：物化一个部门（建节点 + 部门内基础连线） ──

    public record DeptMaterialization(List<Node> nodes, List<Edge> edges, String leadNodeId,
                                      GeneratedDepartment department) {}

    /**
     * 物化一个部门：创建（可选）真人负责人 + 各 AI 岗位节点，建立负责人→AI、协调AI→其余AI 的基础连线，
     * 并为 AI 节点准备工作区与容器。leadNodeId 为部门内第一个 AI（协调节点），便于跨部门连线引用。
     */
    public DeptMaterialization materializeDepartment(String deptId, String name, List<String> roles,
            boolean withHuman, double x, double y, double width, double height, String ownerAccountId) {
        List<Node> nodes = new ArrayList<>();
        List<Edge> edges = new ArrayList<>();
        List<String> nodeIds = new ArrayList<>();

        Node human = null;
        if (withHuman) {
            human = createNode(name + "负责人", NodeType.HUMAN,
                "你是" + name + "的真人负责人，负责接收 AI 求助、审批产出并做最终业务判断。",
                x + H_PAD, y + V_HDR, deptId, name, ownerAccountId);
            nodes.add(human);
            nodeIds.add(human.getId());
        }

        Node coordinator = null;
        int index = 0;
        for (String role : roles) {
            int col = index % COLS;
            int row = index / COLS;
            double nx = x + H_PAD + col * (NODE_W + H_GAP);
            double ny = y + V_HDR + NODE_H + HUMAN_GAP + row * (NODE_H + V_GAP);
            Node ai = createNode(name + "-" + role, NodeType.AI, buildPrompt(name, role),
                nx, ny, deptId, name, ownerAccountId);
            nodes.add(ai);
            nodeIds.add(ai.getId());
            workspaceService.createWorkspaceDir(ai.getId());

            // Execution containers are created lazily and removed after each command.

            if (human != null) {
                Edge e = createEdgeIfMissing(human.getId(), ai.getId());
                if (e != null) edges.add(e);
            }
            if (coordinator == null) {
                coordinator = ai;
            } else {
                Edge e = createEdgeIfMissing(coordinator.getId(), ai.getId());
                if (e != null) edges.add(e);
            }
            index++;
        }

        String leadId = coordinator != null ? coordinator.getId() : (human != null ? human.getId() : null);
        GeneratedDepartment dept = new GeneratedDepartment(deptId, name, x, y, width, height, nodeIds);
        return new DeptMaterialization(nodes, edges, leadId, dept);
    }

    /** 根据部门名（与可选 AI 数量）选取岗位角色，复用预设目录。 */
    public List<String> rolesForDepartment(String name, Integer requestedCount) {
        DepartmentPreset preset = findPreset(name);
        int count = requestedCount != null
            ? Math.max(1, Math.min(8, requestedCount))
            : defaultRoleCount(name, preset);
        return chooseRoles(name, preset, count);
    }

    /** 按 AI 岗位数量估算部门盒子尺寸，与 autoCreate 的布局一致。 */
    public int[] departmentSize(int aiCount) {
        int n = Math.max(1, aiCount);
        int aiRows = Math.max(1, (int) Math.ceil((double) n / COLS));
        int usedCols = Math.min(n, COLS);
        int w = H_PAD * 2 + usedCols * NODE_W + Math.max(0, usedCols - 1) * H_GAP;
        int h = V_HDR + NODE_H + HUMAN_GAP + aiRows * NODE_H + Math.max(0, aiRows - 1) * V_GAP + BOT_PAD;
        return new int[]{ w, h };
    }

    /** 把部门/岗位预设目录格式化成文本，供 LLM 规划时参考。 */
    public String presetCatalogText() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, DepartmentPreset> entry : PRESETS.entrySet()) {
            sb.append("- ").append(entry.getKey()).append("：")
              .append(String.join("、", entry.getValue().roles())).append('\n');
        }
        return sb.toString();
    }
}
