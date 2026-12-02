package com.ainodes.modules.topology.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Transactional;

import com.ainodes.modules.topology.domain.Edge;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeStatus;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.topology.domain.IntegrationProvider;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeRepository;
import com.ainodes.modules.topology.infrastructure.persistence.EdgeBlockRepository;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.ContextSnapshotRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.ExecutionRunRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.MemoryFactRepository;
import com.ainodes.platform.realtime.WebSocketService;
import com.ainodes.modules.identity.infrastructure.persistence.AccountRepository;
import com.ainodes.modules.workspace.application.ContainerService;
import com.ainodes.modules.workspace.application.WorkspaceService;

import jakarta.annotation.PreDestroy;

@Service
@Order(Ordered.LOWEST_PRECEDENCE)
public class NodeService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(NodeService.class);

    private final ExecutorService deletionCleanupExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "node-deletion-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    private com.ainodes.modules.identity.application.WorkspaceAccessService workspaceAccess;
    @Autowired
    private NodeRepository nodeRepo;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private EdgeRepository edgeRepo;

    @Autowired
    private EdgeBlockRepository edgeBlockRepo;

    @Autowired
    private MessageRepository messageRepo;

    @Autowired
    private ContextSnapshotRepository contextSnapshotRepo;

    @Autowired
    private ExecutionRunRepository executionRunRepo;

    @Autowired
    private MemoryFactRepository memoryFactRepo;

    @Autowired
    private ContainerService containerService;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private WebSocketService wsService;

    @Autowired
    private NodeResponsibilityValidator responsibilityValidator;

    @Override
    public void run(ApplicationArguments args) {
        // New spaces start empty. Never create globally owned startup nodes.
    }

    public void initDefaultNodes() {
        if (nodeRepo.count() == 0) {
            Node human = new Node();
            human.setId(UUID.randomUUID().toString());
            human.setName("真人操作者");
            human.setType(NodeType.HUMAN);
            human.setStatus(NodeStatus.IDLE);
            human.setPositionX(400);
            human.setPositionY(300);
            human.setCreatedAt(LocalDateTime.now());
            nodeRepo.save(human);

            String[] defaultPrompts = {
                "你是需求分析节点。负责把真人目标整理为业务流程、用户故事、边界条件和可验收需求；不承担实现工作，缺少信息时提出具体问题。交付需求说明、待确认事项和验收标准。",
                "你是方案设计节点。负责模块边界、数据模型、接口契约、技术约束和演进风险；不包办全部实现。交付技术方案、接口约定和风险清单。",
                "你是前端实现节点。负责 React 页面、组件、交互状态、接口对接和前端验证；不擅自改变产品范围。交付可运行代码、变更说明和验证结果。",
                "你是后端实现节点。负责 Spring Boot API、服务逻辑、数据持久化、校验、权限和后端验证；不擅自定义产品需求。交付可运行代码、接口或数据变更说明和验证结果。",
                "你是代码审查节点。必须读取实际产物并执行必要检查，按严重度给出缺陷证据、修复建议和验收结论；不能只提出建议审查。交付审查报告。",
                "你是测试节点。负责测试策略、用例、边界、实际执行、缺陷复现和验收结论；不以测试建议代替验证。交付测试报告和证据。",
                "你是文档节点。负责收集并核对专业输入，整理 README、使用手册、验收记录和交付说明；不虚构功能。交付面向真人的正式文档。",
                "你是运维节点。负责容器、配置、启动、日志、监控、备份和发布风险；不在配置中写入明文密钥。交付部署运行说明和恢复方案。",
                "你是集成协调节点。负责依赖、接口、阻塞和状态汇总，通过事件等待推进并行任务；不反复询问进度，不替专业节点完成实现。交付状态表和最终汇总。"
            };

            for (int i = 0; i < defaultPrompts.length; i++) {
                Node ai = new Node();
                ai.setId(UUID.randomUUID().toString());
                ai.setName("AI-" + (i + 1));
                ai.setType(NodeType.AI);
                ai.setStatus(NodeStatus.IDLE);
                ai.setPrompt(defaultPrompts[i]);
                ai.setPositionX(120 + (i % 3) * 220);
                ai.setPositionY(80 + (i / 3) * 160);
                ai.setCreatedAt(LocalDateTime.now());
                nodeRepo.save(ai);
                workspaceService.createWorkspaceDir(ai.getId());

            // Execution containers are created lazily and removed after each command.
            }
        }
    }

    @PreDestroy
    public void shutdownDeletionCleanupExecutor() {
        deletionCleanupExecutor.shutdown();
    }

    public Node createNode(String name, String type, String prompt, String integrationProvider,
                           double positionX, double positionY, String ownerAccountId) {
        if (name == null || name.isBlank()) throw new RuntimeException("节点名称不能为空");
        Node node = new Node();
        node.setId(UUID.randomUUID().toString());
        node.setName(name);
        node.setType(NodeType.valueOf(type));
        if (node.getType() == NodeType.INTEGRATION) {
            throw new IllegalArgumentException("此版本仅支持真人和 AI 节点");
        } else if (integrationProvider != null && !integrationProvider.isBlank()) {
            throw new RuntimeException("只有外部节点可以设置集成服务类型");
        }
        node.setPrompt(node.getType() == NodeType.AI ? responsibilityValidator.normalize(prompt) : prompt);
        node.setStatus(NodeStatus.IDLE);
        node.setPositionX(positionX);
        node.setPositionY(positionY);
        node.setCreatedAt(LocalDateTime.now());
        assignOwner(node, ownerAccountId);
        node = nodeRepo.save(node);

        if (NodeType.AI.name().equals(type)) {
            workspaceService.createWorkspaceDir(node.getId());

            // Execution containers are created lazily and removed after each command.
        }

        return node;
    }

    public void updateResponsibility(Node node, String responsibility) {
        if (node == null) throw new IllegalArgumentException("节点不能为空");
        node.setPrompt(node.getType() == NodeType.AI
            ? responsibilityValidator.normalize(responsibility)
            : responsibility);
    }

    public void assignOwner(Node node, String ownerAccountId) {
        String owner = ownerAccountId == null ? "" : ownerAccountId.trim();
        if (owner.isBlank()) {
            if (node.getType() == NodeType.AI) {
                throw new RuntimeException("AI 节点必须指定唯一责任人");
            }
            node.setOwnerAccountId(null);
            return;
        }
        if (!accounts.existsByIdAndEnabledTrue(owner)
                || !workspaceAccess.isMember(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), owner)) {
            throw new RuntimeException("责任人账号不存在");
        }
        node.setOwnerAccountId(owner);
    }

    public void assertAiOwnerReady(Node node) {
        if (node.getType() != NodeType.AI) return;
        String owner = node.getOwnerAccountId();
        if (owner == null || owner.isBlank()) {
            throw new RuntimeException("该 AI 节点尚未指定责任人，请先在节点详情面板中指定责任人后再启动。");
        }
        if (!accounts.existsByIdAndEnabledTrue(owner)
                || !workspaceAccess.isMember(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), owner)) {
            throw new RuntimeException("该 AI 节点的责任人账号不存在，请重新指定有效责任人后再启动。");
        }
    }

    @Transactional
    public void deleteNode(String nodeId) {
        Node node = nodeRepo.findById(nodeId).orElse(null);
        if (node == null) return;
        NodeType nodeType = node.getType();

        // 删除与该节点相关的所有消息（包括真人节点收件箱里来自/发往它的对话）
        messageRepo.deleteByFromNodeIdOrToNodeId(nodeId, nodeId);
        contextSnapshotRepo.deleteByNodeId(nodeId);
        executionRunRepo.deleteByNodeId(nodeId);
        memoryFactRepo.deleteByNodeId(nodeId);

        // 删除涉及该节点的连线
        List<Edge> edges = edgeRepo.findBySourceNodeIdOrTargetNodeId(nodeId, nodeId);
        edgeRepo.deleteAll(edges);
        edgeBlockRepo.deleteByNodeAIdOrNodeBId(nodeId, nodeId);

        nodeRepo.deleteById(nodeId);

        runAfterCommit(() -> cleanupDeletedNodeResources(nodeId, nodeType));
    }

    private void runAfterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }

    private void cleanupDeletedNodeResources(String nodeId, NodeType nodeType) {
        deletionCleanupExecutor.submit(com.ainodes.platform.tenancy.WorkspaceContext.capture(() -> {
            try {
                if (nodeType == NodeType.AI) {
                    containerService.destroyContainer(nodeId);
                }
                workspaceService.deleteWorkspace(nodeId);
            } catch (Exception e) {
                log.warn("后台清理节点资源失败: nodeId={}, error={}", nodeId, e.getMessage());
            }
        }));
    }

    public void updateStatus(String nodeId, NodeStatus status) {
        nodeRepo.findById(nodeId).ifPresent(node -> {
            node.setStatus(status);
            // 进入非故障状态时清除上一次的故障原因
            if (status != NodeStatus.ERROR) {
                node.setLastError(null);
                node.setLastErrorAt(null);
            }
            nodeRepo.save(node);
            wsService.pushNodeStatus(node);
        });
    }

    /** 将节点标记为故障，并记录详细原因（供前端告警与排查）。 */
    public void markError(String nodeId, String reason) {
        nodeRepo.findById(nodeId).ifPresent(node -> {
            node.setStatus(NodeStatus.ERROR);
            node.setLastError(reason);
            node.setLastErrorAt(LocalDateTime.now());
            nodeRepo.save(node);
            wsService.pushNodeStatus(node);
        });
    }

    public List<Node> getAllNodes() {
        return nodeRepo.findAll();
    }

    public Node getNode(String nodeId) {
        return nodeRepo.findById(nodeId).orElseThrow(() -> new RuntimeException("节点不存在: " + nodeId));
    }
}
