package com.ainodes.modules.scheduling.infrastructure.persistence;

import com.ainodes.modules.scheduling.domain.WorkTask;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkTaskRepository extends JpaRepository<WorkTask, String> {
    @org.springframework.data.jpa.repository.Query(value = """
        SELECT t.* FROM work_tasks t JOIN (
          SELECT id FROM work_tasks WHERE workspace_id = :workspace AND origin_node_id = :node
          UNION SELECT id FROM work_tasks WHERE workspace_id = :workspace AND coordinator_node_id = :node
          UNION SELECT id FROM work_tasks WHERE workspace_id = :workspace AND current_node_id = :node
          UNION SELECT task_id FROM task_assignments WHERE workspace_id = :workspace AND assigner_node_id = :node
          UNION SELECT task_id FROM task_assignments WHERE workspace_id = :workspace AND assignee_node_id = :node
        ) related ON related.id = t.id
        WHERE t.workspace_id = :workspace ORDER BY t.updated_at DESC NULLS LAST, t.id DESC
        """, nativeQuery = true)
    java.util.List<WorkTask> findForNode(@org.springframework.data.repository.query.Param("workspace") String workspace,
        @org.springframework.data.repository.query.Param("node") String node, org.springframework.data.domain.Pageable page);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select t from WorkTask t where t.id = :id")
    java.util.Optional<WorkTask> lockById(@org.springframework.data.repository.query.Param("id") String id);
}
