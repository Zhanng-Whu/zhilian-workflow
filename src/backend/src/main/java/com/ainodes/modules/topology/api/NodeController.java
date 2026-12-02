package com.ainodes.modules.topology.api;

import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.agent.application.AIService;
import com.ainodes.modules.integration.xiaohongshu.application.XiaohongshuService;
import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.topology.application.NodeService;
import com.ainodes.modules.topology.application.ConnectionCapabilityService;
import com.ainodes.modules.scheduling.engine.ExecutionQueueService;
import com.ainodes.modules.scheduling.engine.MemoryRuntimeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/nodes")
public class NodeController {

    @Autowired private com.ainodes.modules.canvas.application.BoardService boards;
    @Autowired private com.ainodes.modules.scheduling.application.TaskRevisionService taskRevisions;
    @Autowired private com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired private NodeRepository nodeRepo;
    @Autowired private NodeService nodeService;
    @Autowired private ConnectionCapabilityService connectionCapabilityService;
    @Autowired private AIService aiService;
    @Autowired private ExecutionQueueService executionQueue;
    @Autowired private MessageService messageService;
    @Autowired private MemoryRuntimeService memoryRuntimeService;
    @Autowired private com.ainodes.modules.scheduling.application.RecordedContextService recordedContext;
    @Autowired private XiaohongshuService xiaohongshuService;
    @Autowired private com.ainodes.platform.tenancy.TaskControlAuthorization taskControl;

    @GetMapping
    public List<Node> getAllNodes() {
        return nodeRepo.findAll();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Node> getNode(@PathVariable String id) {
        return nodeRepo.findById(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<?> createNode(@RequestBody Map<String, Object> body,
            @RequestHeader(value="If-Match", required=false) String revision,
            @RequestAttribute("currentAccount") Account currentAccount) {
        return versioned(boards.mutate(revision, () -> createNodeInternal(body,currentAccount)));
    }
    private ResponseEntity<?> createNodeInternal(Map<String,Object> body, Account currentAccount) {
        try {
            String name = (String) body.get("name");
            String type = (String) body.getOrDefault("type", "AI");
            String integrationProvider = body.get("integrationProvider") == null
                ? null : String.valueOf(body.get("integrationProvider"));
            String prompt = (String) body.get("prompt");
            double x = body.containsKey("positionX") ? ((Number) body.get("positionX")).doubleValue() : 100;
            double y = body.containsKey("positionY") ? ((Number) body.get("positionY")).doubleValue() : 100;
            String ownerAccountId = currentAccount != null ? currentAccount.getId() : null;

            Node node = nodeService.createNode(name, type, prompt, integrationProvider, x, y, ownerAccountId);
            if (node.getType() == NodeType.INTEGRATION
                    && node.getIntegrationProvider() == IntegrationProvider.XIAOHONGSHU) {
                xiaohongshuService.ensureConnection(node.getId());
            }
            return ResponseEntity.ok(node);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateNode(@PathVariable String id, @RequestBody Map<String,Object> body,
            @RequestHeader(value="If-Match", required=false) String revision) {
        return versioned(boards.mutate(revision, () -> updateNodeInternal(id,body)));
    }
    private ResponseEntity<?> updateNodeInternal(String id,Map<String,Object> body) {
        try {
            return nodeRepo.findById(id).map(node -> {
                if (body.containsKey("name")) node.setName((String) body.get("name"));
                if (body.containsKey("prompt")) nodeService.updateResponsibility(node, (String) body.get("prompt"));
                if (body.containsKey("ownerAccountId")) nodeService.assignOwner(node, (String) body.get("ownerAccountId"));
                if (body.containsKey("departmentId")) {
                    String dept = (String) body.get("departmentId");
                    node.setDepartmentId(dept == null || dept.isBlank() ? null : dept);
                }
                if (body.containsKey("departmentName")) {
                    String deptName = (String) body.get("departmentName");
                    node.setDepartmentName(deptName == null || deptName.isBlank() ? null : deptName);
                }
                if (body.containsKey("positionX")) node.setPositionX(((Number) body.get("positionX")).doubleValue());
                if (body.containsKey("positionY")) node.setPositionY(((Number) body.get("positionY")).doubleValue());
                return ResponseEntity.ok(nodeRepo.save(node));
            }).orElse(ResponseEntity.notFound().build());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteNode(@PathVariable String id, @RequestHeader(value="If-Match", required=false) String revision) {
        return versioned(boards.mutate(revision, () -> deleteNodeInternal(id)));
    }
    private ResponseEntity<?> deleteNodeInternal(String id) {
        try {
            if (!nodeRepo.existsById(id)) {
                return ResponseEntity.ok(Map.of("success", true, "alreadyDeleted", true));
            }
            nodeService.deleteNode(id);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/{id}/trigger")
    public ResponseEntity<?> triggerNode(@PathVariable String id) {
        try {
            Node node = nodeRepo.findById(id).orElseThrow(() -> new RuntimeException("节点不存在"));
            if (node.getType() != NodeType.AI) {
                return ResponseEntity.badRequest().body(Map.of("error", "只能触发 AI 节点"));
            }
            nodeService.assertAiOwnerReady(node);
            Message trigger=memoryRuntimeService.findTriggerMessage(id);
            if(trigger==null)return ResponseEntity.status(409).body(Map.of("error","没有可恢复的有效任务。已失败或停止的任务须先核对记录，再明确创建新任务。"));
            executionQueue.enqueueTrigger(id,trigger.getId());
            return ResponseEntity.ok(Map.of("success", true, "message", "节点已加入执行队列"));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<?> stopNode(@PathVariable String id) {
        Node node=nodeRepo.findById(id).orElse(null);
        if (node==null) return ResponseEntity.notFound().build();
        taskControl.requireNode(node);
        executionQueue.stopNode(id);
        return ResponseEntity.ok(Map.of("success", true, "message", "已停止节点；已发出的外部请求可能仍需要核对"));
    }

    @GetMapping("/{id}/messages")
    public ResponseEntity<?> getNodeMessages(@PathVariable String id) {
        try {
            return ResponseEntity.ok(messageService.getNodeMessages(id));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "加载节点消息失败：" + e.getMessage()));
        }
    }

    @PostMapping("/{id}/messages")
    public ResponseEntity<?> sendMessage(@PathVariable String id, @RequestBody Map<String, Object> body) {
        try {
            Node targetNode = nodeRepo.findById(id).orElseThrow(() -> new RuntimeException("节点不存在"));
            if (targetNode.getType() != NodeType.AI) {
                return ResponseEntity.badRequest().body(Map.of("error", "真人消息只能发送给 AI 节点；外部节点请使用其专用操作面板"));
            }
            // 优先使用前端传入的具体真人节点；缺省时在当前可通信的真人节点中选择
            String fromNodeId = body.get("fromNodeId") == null ? null : String.valueOf(body.get("fromNodeId"));
            Node humanNode = resolveHumanSender(fromNodeId, id);
            String humanNodeId = humanNode.getId();

            String content = body.get("content") == null ? null : String.valueOf(body.get("content"));
            List<String> attachFiles = parseStringList(body.get("attachFiles"));
            if ((content == null || content.isBlank()) && attachFiles.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", "消息内容或附件不能为空"));
            }
            if (content == null || content.isBlank()) {
                content = "请阅读附件，并基于附件内容推进工作。";
            }
            String taskId = body.containsKey("taskId") ? (String) body.get("taskId") : null;
            if (!connectionCapabilityService.canCommunicate(humanNodeId, id)) {
                return ResponseEntity.badRequest().body(Map.of("error", "当前拓扑不允许真人节点访问目标节点；同部门可直接通信，不同部门必须存在显式连线"));
            }
            nodeService.assertAiOwnerReady(targetNode);

            if(taskId!=null && !taskId.isBlank() && !attachFiles.isEmpty())throw new IllegalArgumentException("普通讨论不能更换任务输入，请使用完整指令修订并选择明确版本");
            var options = body.get("taskOptions") == null ? null : json.convertValue(body.get("taskOptions"),
                com.ainodes.modules.scheduling.application.TaskContractPolicy.Options.class);
            Message msg = taskId == null || taskId.isBlank()
                ? taskRevisions.start(humanNodeId,id,content,options,attachFiles)
                : taskRevisions.discuss(taskId,humanNodeId,id,content);

            return ResponseEntity.ok(msg);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{id}/context")
    public ResponseEntity<?> getContext(@PathVariable String id, @RequestParam(required = false) String runId) {
        return ResponseEntity.ok(recordedContext.read(id,runId));
    }

    private List<String> parseStringList(Object value) {
        if (value == null) return List.of();
        if (value instanceof List<?> list) {
            return list.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::valueOf)
                .filter(s -> !s.isBlank())
                .toList();
        }
        if (value instanceof String text && !text.isBlank()) {
            return List.of(text);
        }
        return List.of();
    }

    private Node resolveHumanSender(String requestedFromNodeId, String targetNodeId) {
        if (requestedFromNodeId != null && !requestedFromNodeId.isBlank()) {
            Node sender = nodeRepo.findById(requestedFromNodeId)
                .orElseThrow(() -> new RuntimeException("发送方真人节点不存在"));
            if (sender.getType() != NodeType.HUMAN) {
                throw new RuntimeException("发送方必须是真人节点");
            }
            if (!java.util.Objects.equals(sender.getOwnerAccountId(), com.ainodes.platform.tenancy.WorkspaceContext.accountId()))
                throw new SecurityException("只能使用本人绑定的真人节点发送消息");
            return sender;
        }

        List<Node> reachableHumans = nodeRepo.findAll().stream()
            .filter(n -> n.getType() == NodeType.HUMAN)
            .filter(n -> java.util.Objects.equals(n.getOwnerAccountId(), com.ainodes.platform.tenancy.WorkspaceContext.accountId()))
            .filter(n -> connectionCapabilityService.canCommunicate(n.getId(), targetNodeId))
            .toList();
        if (!reachableHumans.isEmpty()) {
            return reachableHumans.get(0);
        }

        throw new RuntimeException("找不到可访问目标节点的真人节点；跨部门发送前必须先建立显式连线");
    }
    private ResponseEntity<?> versioned(ResponseEntity<?> response) {
        return response; // BoardService attached the exact revision before committing.
    }
}
