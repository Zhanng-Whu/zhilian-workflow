package com.ainodes.modules.scheduling.infrastructure.persistence;

import com.ainodes.modules.scheduling.domain.ExecutionRun;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExecutionRunRepository extends JpaRepository<ExecutionRun, String> {
    List<ExecutionRun> findTop20ByWorkspaceIdAndNodeIdOrderByStartedAtDescIdDesc(String workspaceId, String nodeId);
    interface TaskFailure { String getTaskId(); String getErrorMessage(); }
    @org.springframework.data.jpa.repository.Query(value = """
        SELECT DISTINCT ON (r.task_id) r.task_id AS "taskId", r.error_message AS "errorMessage"
        FROM execution_runs r JOIN work_tasks t ON t.id = r.task_id AND t.workspace_id = r.workspace_id
        WHERE r.workspace_id = :workspace AND r.task_id IN (:tasks)
          AND r.instruction_revision = t.instruction_revision AND r.error_message ~ '[^[:space:]]'
        ORDER BY r.task_id, r.started_at DESC NULLS LAST, r.id DESC
        """, nativeQuery = true)
    List<TaskFailure> latestFailures(@org.springframework.data.repository.query.Param("workspace") String workspace,
        @org.springframework.data.repository.query.Param("tasks") java.util.Collection<String> tasks);
    List<ExecutionRun> findByNodeIdOrderByStartedAtDesc(String nodeId);
    List<ExecutionRun> findByTaskIdOrderByStartedAtDesc(String taskId);
    void deleteByNodeId(String nodeId);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update ExecutionRun r set r.status = :status, r.finishedAt = :finished, r.errorMessage = :reason where r.id = :id and r.finishedAt is null")
    int finishOpenRun(@org.springframework.data.repository.query.Param("id") String id,
        @org.springframework.data.repository.query.Param("status") String status,
        @org.springframework.data.repository.query.Param("finished") java.time.LocalDateTime finished,
        @org.springframework.data.repository.query.Param("reason") String reason);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update ExecutionRun r set r.status = 'CANCELLED', r.finishedAt = :finished, r.errorMessage = '用户已停止任务；迟到结果不可继续执行' where r.taskId = :taskId and r.finishedAt is null")
    int cancelOpenForTask(@org.springframework.data.repository.query.Param("taskId") String taskId,
        @org.springframework.data.repository.query.Param("finished") java.time.LocalDateTime finished);
}
