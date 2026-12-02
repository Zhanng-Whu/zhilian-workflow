-- Node workflow lookup uses indexed relationships rather than hydrating the whole workspace.
CREATE INDEX idx_tasks_workspace_origin ON work_tasks(workspace_id, origin_node_id, id);
CREATE INDEX idx_tasks_workspace_coordinator ON work_tasks(workspace_id, coordinator_node_id, id);
CREATE INDEX idx_tasks_workspace_current ON work_tasks(workspace_id, current_node_id, id);
CREATE INDEX idx_assignments_workspace_assigner_task ON task_assignments(workspace_id, assigner_node_id, task_id);
CREATE INDEX idx_assignments_workspace_assignee_task ON task_assignments(workspace_id, assignee_node_id, task_id);
CREATE INDEX idx_runs_workspace_task_error ON execution_runs(workspace_id, task_id, instruction_revision, started_at DESC, id DESC)
    WHERE error_message ~ '[^[:space:]]';
CREATE INDEX idx_facts_workspace_node_updated ON memory_facts(workspace_id, node_id, updated_at DESC, id DESC);
