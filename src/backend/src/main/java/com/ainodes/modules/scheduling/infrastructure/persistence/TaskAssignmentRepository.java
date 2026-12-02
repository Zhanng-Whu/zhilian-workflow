package com.ainodes.modules.scheduling.infrastructure.persistence;

import com.ainodes.modules.scheduling.domain.AssignmentStatus;
import com.ainodes.modules.scheduling.domain.TaskAssignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface TaskAssignmentRepository extends JpaRepository<TaskAssignment, String> {
    List<TaskAssignment> findByWorkspaceIdAndTaskIdInOrderByCreatedAtAscIdAsc(String workspaceId, Collection<String> taskIds);
    List<TaskAssignment> findByTaskIdOrderByCreatedAtAsc(String taskId);
    List<TaskAssignment> findByTaskIdAndAssigneeNodeIdOrderByCreatedAtAsc(String taskId, String assigneeNodeId);
    List<TaskAssignment> findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc(String taskId, String assignerNodeId);
    long countByTaskIdAndStatusIn(String taskId, Collection<AssignmentStatus> statuses);
}
