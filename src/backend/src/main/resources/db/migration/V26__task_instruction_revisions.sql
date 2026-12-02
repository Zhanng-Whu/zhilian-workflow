ALTER TABLE work_tasks ADD COLUMN instruction_revision integer NOT NULL DEFAULT 0;
ALTER TABLE task_assignments ADD COLUMN instruction_revision integer NOT NULL DEFAULT 0;
ALTER TABLE task_assignments ALTER COLUMN contract_json TYPE text;
ALTER TABLE messages ADD COLUMN instruction_revision integer NOT NULL DEFAULT 0;
ALTER TABLE messages ADD COLUMN artifact_manifest_json text;
ALTER TABLE execution_runs ADD COLUMN instruction_revision integer NOT NULL DEFAULT 0;
ALTER TABLE context_snapshots ADD COLUMN instruction_revision integer NOT NULL DEFAULT 0;
CREATE TABLE task_revisions (
 id varchar(255) PRIMARY KEY, workspace_id varchar(255) NOT NULL REFERENCES team_workspaces(id),
 task_id varchar(255) NOT NULL REFERENCES work_tasks(id), revision integer NOT NULL,
 actor_account_id varchar(255), contract_json text NOT NULL, change_reason text,
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(task_id,revision)
);
ALTER TABLE task_revisions ENABLE ROW LEVEL SECURITY;
ALTER TABLE task_revisions FORCE ROW LEVEL SECURITY;
CREATE POLICY task_revisions_workspace ON task_revisions USING (workspace_id=current_setting('app.workspace_id',true)) WITH CHECK (workspace_id=current_setting('app.workspace_id',true));
GRANT SELECT,INSERT,UPDATE,DELETE ON task_revisions TO cowoker_runtime;
CREATE FUNCTION prevent_old_task_revision_write() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.instruction_revision < OLD.instruction_revision THEN
   RAISE EXCEPTION 'Stale task instruction revision' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER guard_task_instruction_revision BEFORE UPDATE ON work_tasks FOR EACH ROW EXECUTE FUNCTION prevent_old_task_revision_write();
-- Existing tasks remain revision 0, explicitly labelled as legacy until an authorized revision is made.
