package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.TaskAssignmentRepository;
import org.springframework.stereotype.Service;
import java.util.*;

/** Resolves an execution from its durable trigger, never from the latest unrelated assignment. */
@Service
public class AssignmentExecutionScope {
    private static final Set<AssignmentStatus> CLOSED = EnumSet.of(
        AssignmentStatus.COMPLETED, AssignmentStatus.FAILED, AssignmentStatus.CANCELLED, AssignmentStatus.SUPERSEDED);
    private final TaskAssignmentRepository assignments;

    public AssignmentExecutionScope(TaskAssignmentRepository assignments) { this.assignments = assignments; }

    public TaskAssignment resolve(String nodeId, WorkTask task, Message trigger) {
        if (nodeId == null || task == null) return null;
        if (trigger != null && trigger.getAssignmentId() != null) {
            TaskAssignment current = assignments.findById(trigger.getAssignmentId()).orElse(null);
            if (current == null || current.getInstructionRevision()!=task.getInstructionRevision() || !task.getId().equals(current.getTaskId())) return null;
            if (nodeId.equals(current.getAssigneeNodeId())) return open(current) ? current : null;
            if (nodeId.equals(current.getAssignerNodeId()) && current.getParentAssignmentId() != null) {
                return assignments.findById(current.getParentAssignmentId())
                    .filter(parent -> task.getId().equals(parent.getTaskId()))
                    .filter(parent -> nodeId.equals(parent.getAssigneeNodeId()))
                    .filter(this::open).orElse(null);
            }
            return null;
        }
        // A root message or a question with no assignment belongs to that event, not to
        // an arbitrary in-flight branch assigned to the same employee.
        if (trigger != null || nodeId.equals(task.getCoordinatorNodeId())) return null;
        List<TaskAssignment> active = assignments
            .findByTaskIdAndAssigneeNodeIdOrderByCreatedAtAsc(task.getId(), nodeId).stream()
            .filter(this::open).toList();
        return active.size() == 1 ? active.get(0) : null;
    }

    public Set<String> visible(String nodeId, String taskId, String assignmentId) {
        Set<String> scope = new HashSet<>();
        if (assignmentId == null || taskId == null) return scope;
        TaskAssignment current = assignments.findById(assignmentId).orElse(null);
        if (current == null || !taskId.equals(current.getTaskId())) return scope;
        scope.add(current.getId());
        String parentScope;
        if (nodeId.equals(current.getAssigneeNodeId())) parentScope = current.getId();
        else if (nodeId.equals(current.getAssignerNodeId())) {
            parentScope = current.getParentAssignmentId();
            if (parentScope != null) assignments.findById(parentScope)
                .filter(parent -> taskId.equals(parent.getTaskId()))
                .filter(parent -> nodeId.equals(parent.getAssigneeNodeId()))
                .ifPresent(parent -> scope.add(parent.getId()));
        } else return scope;
        assignments.findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc(taskId, nodeId).stream()
            .filter(child -> Objects.equals(parentScope, child.getParentAssignmentId()))
            .map(TaskAssignment::getId).forEach(scope::add);
        return scope;
    }

    private boolean open(TaskAssignment assignment) { return !CLOSED.contains(assignment.getStatus()); }
}
