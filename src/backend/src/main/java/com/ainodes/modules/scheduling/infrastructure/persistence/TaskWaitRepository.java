package com.ainodes.modules.scheduling.infrastructure.persistence;

import com.ainodes.modules.scheduling.domain.TaskWait;
import com.ainodes.modules.scheduling.domain.TaskWaitStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TaskWaitRepository extends JpaRepository<TaskWait, String> {
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("update TaskWait w set w.status=com.ainodes.modules.scheduling.domain.TaskWaitStatus.WOKEN, w.wokenAt=:now where w.id=:id and w.status=com.ainodes.modules.scheduling.domain.TaskWaitStatus.ACTIVE")
    int wakeIfActive(@org.springframework.data.repository.query.Param("id") String id, @org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    List<TaskWait> findByStatusOrderByCreatedAtAsc(TaskWaitStatus status);
    List<TaskWait> findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc(
        String taskId, String nodeId, TaskWaitStatus status);
}
