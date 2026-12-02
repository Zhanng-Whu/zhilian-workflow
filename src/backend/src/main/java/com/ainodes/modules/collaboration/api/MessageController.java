package com.ainodes.modules.collaboration.api;

import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.topology.application.NodeService;
import com.ainodes.modules.topology.application.ConnectionCapabilityService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/messages")
public class MessageController {

    @Autowired private com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository tasks;
    @Autowired private com.ainodes.modules.scheduling.application.TaskInstructionService instructions;
    @Autowired private MessageRepository messageRepo;
    @Autowired private NodeRepository nodeRepo;
    @Autowired private MessageService messageService;
    @Autowired private NodeService nodeService;
    @Autowired private ConnectionCapabilityService connectionCapabilityService;
    @Autowired private com.ainodes.modules.collaboration.application.MessageBrowseService browse;

    @GetMapping("/page")
    public ResponseEntity<?> page(@RequestParam(defaultValue="50") int limit,
            @RequestParam(required=false) String before, @RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="") String nodeId) {
        try { return ResponseEntity.ok(browse.page(limit,before,q,nodeId)); }
        catch (IllegalArgumentException e) { return ResponseEntity.badRequest().body(Map.of("error",e.getMessage())); }
    }

    @GetMapping("/approvals")
    public ResponseEntity<?> approvals(@RequestParam(defaultValue="50") int limit,
            @RequestParam(required=false) String before, @RequestParam(defaultValue="") String nodeId) {
        try { return ResponseEntity.ok(browse.approvals(limit,before,nodeId)); }
        catch (IllegalArgumentException e) { return ResponseEntity.badRequest().body(Map.of("error",e.getMessage())); }
    }

    /** 全局消息流，按时间正序返回，供前端"对话/活动"视图使用 */
    @GetMapping
    public ResponseEntity<?> getAllMessages() {
        try {
            return ResponseEntity.ok(messageRepo.findAll().stream()
                .sorted(java.util.Comparator.comparing(Message::getCreatedAt,
                    java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList());
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "加载消息流失败：" + e.getMessage()));
        }
    }

    @PostMapping("/{id}/approve")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<?> approveMessage(@PathVariable String id) {
        var task=messageRepo.findTaskIdByMessageId(id).flatMap(tasks::lockById).orElse(null);
        return messageRepo.lockById(id).map(msg -> {
            if(task!=null && (task.getStatus().isTerminal() || msg.getInstructionRevision()!=task.getInstructionRevision()))
                return ResponseEntity.status(409).body(Map.of("error","任务已结束或要求已修订，此审批失效"));
            if(msg.getTaskId()!=null && task==null)return ResponseEntity.notFound().build();
            if (msg.getType() != MessageType.APPROVAL_REQUEST) {
                return ResponseEntity.badRequest().body(Map.of("error", "不是审批请求"));
            }
            if (msg.isProcessed()) {
                return ResponseEntity.badRequest().body(Map.of("error", "该审批请求已处理"));
            }
            try {
                validateApprovalTargetOwner(msg);
            } catch (Exception e) {
                return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
            }

            String humanNodeId = resolveApprovalActor(msg);
            instructions.verifyArtifacts(msg);
            if (!connectionCapabilityService.canCommunicate(humanNodeId, msg.getFromNodeId())) {
                return ResponseEntity.badRequest().body(Map.of("error", "当前拓扑不允许真人节点向该 AI 返回审批结果"));
            }

            // Create approval result message
            messageService.createStructuredMessage(humanNodeId, msg.getFromNodeId(),
                "审批已通过。", MessageType.APPROVAL_RESULT, List.of(),
                msg.getTaskId(), msg.getId(), "审批已通过。", MessageIntent.APPROVAL_RESULT,
                msg.getAssignmentId(), false, "{\"decision\":\"APPROVED\"}", true);

            msg.setProcessed(true);
            messageRepo.save(msg);
            return ResponseEntity.ok(Map.of("success", true));
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/reject")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<?> rejectMessage(@PathVariable String id,
                                            @RequestBody(required = false) Map<String, String> body) {
        var task=messageRepo.findTaskIdByMessageId(id).flatMap(tasks::lockById).orElse(null);
        return messageRepo.lockById(id).map(msg -> {
            if(task!=null && (task.getStatus().isTerminal() || msg.getInstructionRevision()!=task.getInstructionRevision()))
                return ResponseEntity.status(409).body(Map.of("error","任务已结束或要求已修订，此审批失效"));
            if(msg.getTaskId()!=null && task==null)return ResponseEntity.notFound().build();
            if (msg.getType() != MessageType.APPROVAL_REQUEST) {
                return ResponseEntity.badRequest().body(Map.of("error", "不是审批请求"));
            }
            if (msg.isProcessed()) {
                return ResponseEntity.badRequest().body(Map.of("error", "该审批请求已处理"));
            }
            try {
                validateApprovalTargetOwner(msg);
            } catch (Exception e) {
                return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
            }

            String reason = body != null ? body.getOrDefault("reason", "已驳回。") : "已驳回。";

            String humanNodeId = resolveApprovalActor(msg);
            instructions.verifyArtifacts(msg);
            if (!connectionCapabilityService.canCommunicate(humanNodeId, msg.getFromNodeId())) {
                return ResponseEntity.badRequest().body(Map.of("error", "当前拓扑不允许真人节点向该 AI 返回审批结果"));
            }

            messageService.createStructuredMessage(humanNodeId, msg.getFromNodeId(),
                "审批被驳回。\n\n原因：\n" + reason + "\n\n请根据驳回原因继续修改，并在完成后重新提交审批。",
                MessageType.APPROVAL_RESULT, List.of(),
                msg.getTaskId(), msg.getId(), "审批被驳回：" + reason,
                MessageIntent.APPROVAL_RESULT, msg.getAssignmentId(), true,
                "{\"decision\":\"REJECTED\"}", true);

            msg.setProcessed(true);
            messageRepo.save(msg);
            return ResponseEntity.ok(Map.of("success", true));
        }).orElse(ResponseEntity.notFound().build());
    }

    private void validateApprovalTargetOwner(Message msg) {
        nodeRepo.findById(msg.getFromNodeId())
            .filter(n -> n.getType() == NodeType.AI)
            .ifPresent(nodeService::assertAiOwnerReady);
    }

    private String resolveApprovalActor(Message msg) {
        String accountId = com.ainodes.platform.tenancy.WorkspaceContext.accountId();
        return nodeRepo.findById(msg.getToNodeId())
            .filter(n -> n.getType() == NodeType.HUMAN)
            .filter(n -> accountId != null && accountId.equals(n.getOwnerAccountId()))
            .map(Node::getId)
            .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                "只有此请求指定真人节点的责任人可以响应审批"));
    }
}
