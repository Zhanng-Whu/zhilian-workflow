package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.TaskAssignmentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import java.util.*;

/** Safety constraints on the task graph, independent of model phrasing and tool-call IDs. */
@Service
public class DelegationPolicy {
    private final TaskAssignmentRepository assignments;
    private final ObjectMapper mapper;
    public DelegationPolicy(TaskAssignmentRepository assignments, ObjectMapper mapper) {
        this.assignments = assignments; this.mapper = mapper;
    }

    public boolean createsCycle(WorkTask task, String from, String target, TaskAssignment current) {
        if (Objects.equals(from, target) || Objects.equals(task.getCoordinatorNodeId(), target)) return true;
        Set<String> visited = new HashSet<>();
        TaskAssignment ancestor = current;
        while (ancestor != null) {
            if (!task.getId().equals(ancestor.getTaskId()) || !visited.add(ancestor.getId())) return true;
            if (Objects.equals(target, ancestor.getAssignerNodeId())
                    || Objects.equals(target, ancestor.getAssigneeNodeId())) return true;
            ancestor = ancestor.getParentAssignmentId() == null ? null
                : assignments.findById(ancestor.getParentAssignmentId()).orElse(null);
        }
        return false;
    }

    public Optional<TaskAssignment> existing(WorkTask task, String from, String target,
                                              String parentId, String contractJson) {
        return assignments.findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc(task.getId(), from).stream()
            .filter(a -> a.getInstructionRevision()==task.getInstructionRevision() && a.getStatus()!=AssignmentStatus.SUPERSEDED)
            .filter(a -> Objects.equals(target, a.getAssigneeNodeId()))
            .filter(a -> Objects.equals(parentId, a.getParentAssignmentId()))
            .filter(a -> sameContract(contractJson, a.getContractJson())).findFirst();
    }

    private boolean sameContract(String left, String right) {
        try { return mapper.readTree(left).equals(mapper.readTree(right)); }
        catch (Exception ignored) { return Objects.equals(left, right); }
    }
}
