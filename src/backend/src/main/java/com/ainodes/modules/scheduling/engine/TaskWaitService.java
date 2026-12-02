package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.collaboration.domain.MessageIntent;
import com.ainodes.modules.collaboration.domain.MessageType;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.scheduling.domain.AssignmentStatus;
import com.ainodes.modules.scheduling.domain.TaskAssignment;
import com.ainodes.modules.scheduling.domain.TaskWait;
import com.ainodes.modules.scheduling.domain.TaskWaitStatus;
import com.ainodes.modules.scheduling.infrastructure.persistence.TaskAssignmentRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.TaskWaitRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Objects;

/** Owns durable wait conditions and the wake-up barrier for child assignments. */
@Service
public class TaskWaitService {
    @org.springframework.beans.factory.annotation.Autowired private com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository tasks;
    private static final Set<AssignmentStatus> TERMINAL_ASSIGNMENT_STATES = EnumSet.of(
        AssignmentStatus.SUBMITTED, AssignmentStatus.COMPLETED,
        AssignmentStatus.FAILED, AssignmentStatus.CANCELLED);

    private final TaskWaitRepository waits;
    private final TaskAssignmentRepository assignments;
    private final MessageRepository messages;
    private final ExecutionOutboxService outbox;
    private final ObjectMapper objectMapper;

    public TaskWaitService(TaskWaitRepository waits,
                           TaskAssignmentRepository assignments,
                           MessageRepository messages,
                           ExecutionOutboxService outbox,
                           ObjectMapper objectMapper) {
        this.waits = waits;
        this.assignments = assignments;
        this.messages = messages;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public TaskWait register(String taskId, String nodeId, String assignmentId,
                             List<String> waitFor, List<String> wakeOn,
                             String deadline, String reason) {
        validate(taskId, nodeId, assignmentId, waitFor, wakeOn, deadline);
        waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc(taskId, nodeId, TaskWaitStatus.ACTIVE)
            .stream().filter(existing -> Objects.equals(assignmentId, existing.getAssignmentId()))
            .forEach(existing -> {
                existing.setStatus(TaskWaitStatus.CANCELLED);
                waits.save(existing);
            });

        TaskWait wait = new TaskWait();
        wait.setId(UUID.randomUUID().toString());
        wait.setTaskId(taskId);
        if(tasks!=null)tasks.findById(taskId).ifPresent(t->wait.setInstructionRevision(t.getInstructionRevision()));
        wait.setNodeId(nodeId);
        wait.setAssignmentId(assignmentId);
        wait.setWaitForJson(writeList(waitFor));
        wait.setWakeOnJson(writeList(wakeOn == null || wakeOn.isEmpty()
            ? List.of("ALL_COMPLETED", "ANY_BLOCKED", "NEW_QUESTION", "DEADLINE") : wakeOn));
        wait.setDeadlineAt(parseDeadline(deadline));
        wait.setReason(reason);
        wait.setStatus(TaskWaitStatus.ACTIVE);
        return waits.save(wait);
    }

    /** Validate before changing the assignment's state or cancelling an earlier wait. */
    public void validate(String taskId, String nodeId, String assignmentId,
                         List<String> waitFor, List<String> wakeOn, String deadline) {
        if (deadline != null && !deadline.isBlank() && parseDeadline(deadline) == null)
            throw new IllegalArgumentException("INVALID_WAIT_DEADLINE: deadline 必须是有效 ISO-8601 时间");
        if (wakeOn != null && wakeOn.contains("DEADLINE")
                && wakeOn.size() == 1 && parseDeadline(deadline) == null)
            throw new IllegalArgumentException("WAIT_DEADLINE_REQUIRED: 仅按截止时间唤醒时必须提供 deadline");
        if (waitFor == null) return;
        for (String id : waitFor) {
            TaskAssignment child = assignments.findById(id).orElse(null);
            if (child == null || !taskId.equals(child.getTaskId())
                    || !nodeId.equals(child.getAssignerNodeId())
                    || !Objects.equals(assignmentId, child.getParentAssignmentId()))
                throw new IllegalArgumentException("WAIT_TARGET_NOT_OWNED: wait_for 只能包含本轮分支直接创建的子任务，不能等待自己或其他分支");
        }
    }

    public boolean dependenciesSatisfied(String taskId, String nodeId, String assignmentId,
                                          List<String> waitFor) {
        List<TaskAssignment> children = scopedChildren(taskId, nodeId, assignmentId, waitFor);
        if (children.isEmpty()) return false;
        if (waitFor != null && !waitFor.isEmpty()
                && children.size() != waitFor.stream().distinct().count()) return false;
        return children.stream().allMatch(a -> TERMINAL_ASSIGNMENT_STATES.contains(a.getStatus()));
    }

    private List<TaskAssignment> scopedChildren(String taskId, String nodeId, String assignmentId,
                                                List<String> requested) {
        return assignments.findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc(taskId, nodeId).stream()
            .filter(a -> taskId.equals(a.getTaskId()) && nodeId.equals(a.getAssignerNodeId()))
            .filter(a -> Objects.equals(assignmentId, a.getParentAssignmentId()))
            .filter(a -> requested == null || requested.isEmpty() || requested.contains(a.getId())).toList();
    }

    @Transactional(readOnly = true)
    public boolean hasActiveWait(String taskId, String nodeId) {
        return !waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc(taskId, nodeId, TaskWaitStatus.ACTIVE).isEmpty();
    }

    @Transactional
    public void cancelActiveForTask(String taskId) {
        waits.findByStatusOrderByCreatedAtAsc(TaskWaitStatus.ACTIVE).stream()
            .filter(wait -> taskId.equals(wait.getTaskId()))
            .forEach(wait -> {
                wait.setStatus(TaskWaitStatus.CANCELLED);
                waits.save(wait);
            });
    }

    /** Returns true when a newly created message satisfies an active wait. */
    @Transactional
    public boolean shouldWake(Message message) {
        if (message == null || message.getTaskId() == null || message.getToNodeId() == null) return false;
        List<TaskWait> active = waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc(
            message.getTaskId(), message.getToNodeId(), TaskWaitStatus.ACTIVE);
        if (active.isEmpty()) return false;
        boolean wake = false;
        for (TaskWait wait : active) {
            if (matches(wait, message)) {
                wait.setStatus(TaskWaitStatus.WOKEN);
                wait.setWokenAt(LocalDateTime.now());
                waits.save(wait);
                wake = true;
            }
        }
        return wake;
    }

    /**
     * Applies the wait barrier to scheduling. A result submission is queued only when it
     * satisfies the active ALL_COMPLETED condition; without an active wait, normal behavior
     * remains immediate delivery.
     */
    @Transactional
    public boolean shouldEnqueue(Message message) {
        if (message == null || message.getTaskId() == null || message.getToNodeId() == null) return true;
        // Independent assignments to the same employee must not be consumed by another
        // assignment's wait barrier.
        if (message.getIntent() == MessageIntent.TASK_ASSIGNMENT) return true;
        List<TaskWait> active = waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc(
            message.getTaskId(), message.getToNodeId(), TaskWaitStatus.ACTIVE).stream()
            .filter(wait -> belongsToWait(wait, message)).toList();
        if (active.isEmpty()) return true;
        boolean wake = shouldWake(message);
        if (message.getIntent() == MessageIntent.RESULT_SUBMISSION) return wake;
        return wake || message.isRequiresResponse();
    }

    /** Deadline wake-up survives a backend restart because the condition is in PostgreSQL. */
    @Scheduled(fixedDelayString = "${execution.wait-sweep-ms:30000}",
               initialDelayString = "${execution.wait-sweep-ms:30000}")
    @Transactional
    @com.ainodes.platform.tenancy.WorkspaceScheduled
    public void wakeExpired() {
        LocalDateTime now = LocalDateTime.now();
        for (TaskWait wait : waits.findByStatusOrderByCreatedAtAsc(TaskWaitStatus.ACTIVE)) {
            if (wait.getDeadlineAt() == null || wait.getDeadlineAt().isAfter(now)
                    || !readList(wait.getWakeOnJson()).contains("DEADLINE")) continue;
            var task=tasks.lockById(wait.getTaskId()).orElse(null);
            if(task==null || task.getStatus().isTerminal() || task.getInstructionRevision()!=wait.getInstructionRevision())continue;
            if(waits.wakeIfActive(wait.getId(),now)!=1)continue;
            Message deadlineEvent = new Message();
            deadlineEvent.setId(UUID.randomUUID().toString());
            deadlineEvent.setFromNodeId(wait.getNodeId());
            deadlineEvent.setToNodeId(wait.getNodeId());
            deadlineEvent.setContent("等待截止时间已到，请读取当前任务状态并决定继续、汇报或失败。");
            deadlineEvent.setSummary("等待截止时间已到：" + wait.getReason());
            deadlineEvent.setType(MessageType.CHAT);
            deadlineEvent.setIntent(MessageIntent.WAIT_DEADLINE);
            deadlineEvent.setTaskId(wait.getTaskId());
            deadlineEvent.setInstructionRevision(wait.getInstructionRevision());
            deadlineEvent.setAssignmentId(wait.getAssignmentId());
            deadlineEvent.setRequiresResponse(true);
            deadlineEvent.setExecutionRequired(true);
            deadlineEvent.setStructuredPayload("{\"reason\":" + jsonString(wait.getReason()) + "}");
            deadlineEvent.setProcessed(false);
            messages.save(deadlineEvent);
            outbox.enqueue(wait.getNodeId(), deadlineEvent.getId(), false);
        }
    }

    private boolean matches(TaskWait wait, Message message) {
        if (!belongsToWait(wait, message)) return false;
        List<String> wakeOn = readList(wait.getWakeOnJson());
        MessageIntent intent = message.getIntent() == null ? MessageIntent.LEGACY_CHAT : message.getIntent();
        if (wakeOn.contains("NEW_QUESTION")
            && (intent == MessageIntent.QUESTION || intent == MessageIntent.QUESTION_ANSWER
                || intent == MessageIntent.PERMISSION_REQUEST || intent == MessageIntent.APPROVAL_RESULT
                || (intent == MessageIntent.LEGACY_CHAT
                    && !java.util.Objects.equals(message.getFromNodeId(), message.getToNodeId())))) return true;
        if (wakeOn.contains("ANY_BLOCKED")
            && (intent == MessageIntent.BLOCKER || intent == MessageIntent.SYSTEM_ERROR)) return true;
        if (wakeOn.contains("DEADLINE") && wait.getDeadlineAt() != null
            && !wait.getDeadlineAt().isAfter(LocalDateTime.now())) return true;
        if (intent != MessageIntent.RESULT_SUBMISSION && intent != MessageIntent.RESULT_REVIEW
                && intent != MessageIntent.BLOCKER && intent != MessageIntent.SYSTEM_ERROR) return false;
        if (!wakeOn.contains("ALL_COMPLETED")) return false;

        return dependenciesSatisfied(wait.getTaskId(), wait.getNodeId(), wait.getAssignmentId(),
            readList(wait.getWaitForJson()));
    }

    private boolean belongsToWait(TaskWait wait, Message message) {
        if (wait.getInstructionRevision()!=message.getInstructionRevision())return false;
        if (!Objects.equals(wait.getTaskId(), message.getTaskId())
                || !Objects.equals(wait.getNodeId(), message.getToNodeId())) return false;
        if (Objects.equals(wait.getAssignmentId(), message.getAssignmentId())) return true;
        if (message.getAssignmentId() == null) return false;
        TaskAssignment child = assignments.findById(message.getAssignmentId()).orElse(null);
        return child != null && wait.getTaskId().equals(child.getTaskId())
            && wait.getNodeId().equals(child.getAssignerNodeId())
            && Objects.equals(wait.getAssignmentId(), child.getParentAssignmentId());
    }

    private String writeList(List<String> values) {
        try { return objectMapper.writeValueAsString(values == null ? List.of() : values); }
        catch (Exception e) { throw new IllegalStateException("等待条件序列化失败", e); }
    }

    private String jsonString(String value) {
        try { return objectMapper.writeValueAsString(value == null ? "" : value); }
        catch (Exception e) { return "\"\""; }
    }

    private List<String> readList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return objectMapper.readValue(json, new TypeReference<List<String>>() {}); }
        catch (Exception e) { return List.of(); }
    }

    private LocalDateTime parseDeadline(String value) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        try { return LocalDateTime.parse(normalized); }
        catch (DateTimeParseException ignored) { }
        try { return OffsetDateTime.parse(normalized).toInstant()
            .atZone(ZoneId.systemDefault()).toLocalDateTime(); }
        catch (DateTimeParseException ignored) { }
        try { return ZonedDateTime.parse(normalized).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(); }
        catch (DateTimeParseException ignored) { return null; }
    }
}
