package com.ainodes.modules.scheduling.api;

import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.collaboration.infrastructure.persistence.*;
import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.*;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.modules.topology.infrastructure.persistence.*;
import com.ainodes.modules.scheduling.engine.MemoryRuntimeService;
import com.ainodes.modules.workspace.application.WorkspaceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
public class RuntimeController {

    @Autowired private NodeRepository nodeRepo;
    @Autowired private com.ainodes.modules.scheduling.engine.ExecutionAttemptService attempts;
    @Autowired private WorkTaskRepository taskRepo;
    @Autowired private TaskAssignmentRepository assignmentRepo;
    @Autowired private MessageRepository messageRepo;
    @Autowired private ExecutionRunRepository runRepo;
    @Autowired private ContextSnapshotRepository snapshotRepo;
    @Autowired private MemoryFactRepository memoryFactRepo;
    @Autowired private WorkspaceService workspaceService;
    @Autowired private MemoryRuntimeService memoryRuntimeService;

    @Autowired private com.ainodes.modules.scheduling.engine.TaskWaitService taskWaits;
    @Autowired private com.ainodes.modules.humaninteraction.application.HumanRequestService humanRequests;
    @Autowired private com.ainodes.platform.tenancy.WorkspaceQuotaService quota;
    @Autowired private com.ainodes.platform.tenancy.WorkspaceFiles files;
    @Autowired private com.ainodes.platform.tenancy.TaskControlAuthorization taskControl;
    @Autowired private com.ainodes.modules.identity.application.AuditService audit;

    @PostMapping("/runtime/tasks/{taskId}/stop")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<?> stopTask(@PathVariable String taskId) {
        WorkTask task = taskRepo.lockById(taskId).orElse(null);
        if (task == null) return ResponseEntity.notFound().build();
        taskControl.requireTask(task);
        if (!task.getStatus().isTerminal()) {
            task.setStatus(TaskStatus.CANCELLED);
            task.setCompletedAt(java.time.LocalDateTime.now());
            taskRepo.save(task);
            runRepo.cancelOpenForTask(taskId, java.time.LocalDateTime.now());
            taskWaits.cancelActiveForTask(taskId);
            humanRequests.cancelOpenForTask(taskId);
            messageRepo.findByTaskIdOrderByCreatedAtAsc(taskId).forEach(message -> {
                message.setProcessed(true); message.setExecutionRequired(false); messageRepo.save(message);
            });
            audit.recordOrganization(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(),com.ainodes.platform.tenancy.WorkspaceContext.accountId(),"TASK_STOPPED","TASK",taskId,Map.of());
        }
        return ResponseEntity.ok(task);
    }
    @PostMapping("/runtime/tasks/stop-all")
    @org.springframework.transaction.annotation.Transactional
    public Map<String,Object> stopAllTasks(){
        taskControl.requireAll();
        var tasks=taskRepo.findAll().stream().filter(t->!t.getStatus().isTerminal()).toList();
        for(WorkTask task:tasks)stopTask(task.getId());
        return Map.of("stopped",tasks.size());
    }
    @GetMapping("/runtime/usage")
    public Map<String,Object> getUsage() { return quota.usage(files.spaceDirectory()); }

    @GetMapping("/runtime/tasks")
    public List<WorkTask> getTasks() {
        return taskRepo.findAll().stream()
            .sorted(Comparator.comparing(WorkTask::getUpdatedAt,
                Comparator.nullsLast(Comparator.naturalOrder())).reversed())
            .toList();
    }

    @GetMapping("/runtime/tasks/{taskId}/attempts")
    public ResponseEntity<?> getAttempts(@PathVariable String taskId){
        if(!taskRepo.existsById(taskId))return ResponseEntity.notFound().build();
        return ResponseEntity.ok(attempts.history(taskId));
    }

    @GetMapping("/runtime/tasks/{taskId}/messages")
    public List<Message> getTaskMessages(@PathVariable String taskId) {
        return messageRepo.findByTaskIdOrderByCreatedAtAsc(taskId);
    }

    @GetMapping("/nodes/{nodeId}/workflow")
    public ResponseEntity<?> getNodeWorkflow(@PathVariable String nodeId) {
        if (!nodeRepo.existsById(nodeId)) return ResponseEntity.notFound().build();

        String workspace = com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId();
        List<WorkTask> tasks = taskRepo.findForNode(workspace, nodeId, org.springframework.data.domain.PageRequest.of(0, 20));
        List<String> taskIds = tasks.stream().map(WorkTask::getId).toList();
        List<TaskAssignment> selectedAssignments = taskIds.isEmpty() ? List.of()
            : assignmentRepo.findByWorkspaceIdAndTaskIdInOrderByCreatedAtAscIdAsc(workspace, taskIds);
        Map<String,List<TaskAssignment>> byTask = selectedAssignments.stream().collect(Collectors.groupingBy(TaskAssignment::getTaskId));
        Set<String> participantIds = selectedAssignments.stream()
            .flatMap(a -> java.util.stream.Stream.of(a.getAssignerNodeId(), a.getAssigneeNodeId()))
            .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, Node> nodes = participantIds.isEmpty() ? Map.of() : nodeRepo.findAllById(participantIds).stream()
            .collect(Collectors.toMap(Node::getId, Function.identity(), (left, right) -> left));
        Map<String,List<Map<String,Object>>> taskAttempts = attempts.historyForTasks(taskIds);
        Map<String,String> failures = taskIds.isEmpty() ? Map.of() : runRepo.latestFailures(workspace, taskIds).stream()
            .collect(Collectors.toMap(ExecutionRunRepository.TaskFailure::getTaskId, ExecutionRunRepository.TaskFailure::getErrorMessage));

        List<Map<String, Object>> views = tasks.stream().map(task -> {
            Map<String, Object> taskView = new LinkedHashMap<>();
            taskView.put("id", task.getId());
            taskView.put("title", task.getTitle());
            taskView.put("status", task.getStatus().name());
            taskView.put("instructionRevision",task.getInstructionRevision());
            taskView.put("contractJson",task.getContractJson());
            taskView.put("originNodeId", task.getOriginNodeId());
            taskView.put("coordinatorNodeId", task.getCoordinatorNodeId());
            taskView.put("currentNodeId", task.getCurrentNodeId());
            taskView.put("roundCount", task.getRoundCount());
            taskView.put("attempts", taskAttempts.getOrDefault(task.getId(), List.of()));
            taskView.put("lastError", failures.getOrDefault(task.getId(), ""));
            taskView.put("createdAt", task.getCreatedAt());
            taskView.put("updatedAt", task.getUpdatedAt());
            taskView.put("completedAt", task.getCompletedAt());
            taskView.put("assignments", byTask.getOrDefault(task.getId(), List.of()).stream()
                .map(assignment -> assignmentView(assignment, nodes))
                .toList());
            return taskView;
        }).toList();

        return ResponseEntity.ok(Map.of("nodeId", nodeId, "tasks", views));
    }

    private Map<String, Object> assignmentView(TaskAssignment assignment, Map<String, Node> nodes) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", assignment.getId());
        view.put("taskId", assignment.getTaskId());
        view.put("instructionRevision",assignment.getInstructionRevision());
        view.put("parentAssignmentId", assignment.getParentAssignmentId());
        view.put("assignerNodeId", assignment.getAssignerNodeId());
        view.put("assignerName", nodeName(nodes, assignment.getAssignerNodeId()));
        view.put("assigneeNodeId", assignment.getAssigneeNodeId());
        view.put("assigneeName", nodeName(nodes, assignment.getAssigneeNodeId()));
        view.put("objective", assignment.getObjective());
        view.put("status", assignment.getStatus().name());
        view.put("createdAt", assignment.getCreatedAt());
        view.put("updatedAt", assignment.getUpdatedAt());
        view.put("completedAt", assignment.getCompletedAt());
        return view;
    }

    private String nodeName(Map<String, Node> nodes, String nodeId) {
        Node node = nodes.get(nodeId);
        return node == null ? "已删除节点" : node.getName();
    }

    @GetMapping("/nodes/{nodeId}/memory")
    public ResponseEntity<?> getNodeMemory(@PathVariable String nodeId) {
        return nodeRepo.findById(nodeId)
            .map(node -> {
                Map<String, String> files = Map.of(
                    "MEMORY.md", readMemory(nodeId, "memory/MEMORY.md"),
                    "TASKS.md", readMemory(nodeId, "memory/TASKS.md"),
                    "DECISIONS.md", readMemory(nodeId, "memory/DECISIONS.md")
                );
                String workspace = com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId();
                List<ExecutionRun> recentRuns = runRepo.findTop20ByWorkspaceIdAndNodeIdOrderByStartedAtDescIdDesc(workspace, nodeId);
                Set<String> triggerIds = recentRuns.stream().map(ExecutionRun::getTriggerMessageId).filter(id -> id != null && !id.isBlank()).collect(Collectors.toSet());
                return ResponseEntity.ok(Map.of(
                    "nodeId", nodeId,
                    "triggerMessages", triggerIds.isEmpty() ? List.of() : messageRepo.findByWorkspaceIdAndIdIn(workspace, triggerIds),
                    "files", files,
                    "recentRuns", recentRuns,
                    "recentSnapshots", snapshotRepo.metadataForNode(workspace, nodeId, org.springframework.data.domain.PageRequest.of(0, 10)).stream()
                        .map(this::snapshotMetadata)
                        .toList(),
                    "facts", memoryFactRepo.findTop50ByWorkspaceIdAndNodeIdOrderByUpdatedAtDescIdDesc(workspace, nodeId)
                ));
            })
            .orElse(ResponseEntity.notFound().build());
    }

    private Map<String, Object> snapshotMetadata(ContextSnapshotRepository.Metadata snapshot) {
        return Map.of(
            "id", snapshot.getId(),
            "nodeId", snapshot.getNodeId(),
            "taskId", snapshot.getTaskId() == null ? "" : snapshot.getTaskId(),
            "runId", snapshot.getRunId() == null ? "" : snapshot.getRunId(),
            "content", "",
            "messageCount", snapshot.getMessageCount(),
            "estimatedTokens", snapshot.getEstimatedTokens(),
            "createdAt", snapshot.getCreatedAt()
        );
    }

    private String readMemory(String nodeId, String fileName) {
        try {
            return workspaceService.readArtifact(nodeId, fileName);
        } catch (Exception e) {
            return "（暂不可读：" + e.getMessage() + "）";
        }
    }
}
