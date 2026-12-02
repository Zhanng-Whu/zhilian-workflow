CREATE TABLE execution_attempts (
 id varchar(255) PRIMARY KEY, workspace_id varchar(255) NOT NULL REFERENCES team_workspaces(id),
 task_id varchar(255) NOT NULL REFERENCES work_tasks(id), instruction_revision integer NOT NULL,
 node_id varchar(255) NOT NULL, trigger_message_id varchar(255) NOT NULL,
 run_id varchar(255), kind varchar(20) NOT NULL, status varchar(40) NOT NULL,
 reserved_tokens bigint NOT NULL DEFAULT 0, provider_ms bigint NOT NULL DEFAULT 0,
 started_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, finished_at timestamp,
 error_code varchar(80)
);
CREATE INDEX execution_attempts_task ON execution_attempts(workspace_id,task_id,instruction_revision);
CREATE INDEX execution_attempts_step ON execution_attempts(workspace_id,task_id,instruction_revision,node_id,trigger_message_id);
ALTER TABLE execution_attempts ENABLE ROW LEVEL SECURITY;
ALTER TABLE execution_attempts FORCE ROW LEVEL SECURITY;
CREATE POLICY execution_attempts_workspace ON execution_attempts USING (workspace_id=current_setting('app.workspace_id',true)) WITH CHECK (workspace_id=current_setting('app.workspace_id',true));
GRANT SELECT,INSERT,UPDATE,DELETE ON execution_attempts TO cowoker_runtime;
