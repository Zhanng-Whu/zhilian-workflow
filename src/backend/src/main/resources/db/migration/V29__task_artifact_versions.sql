ALTER TABLE artifacts ADD COLUMN task_id varchar(255);
ALTER TABLE artifacts ADD COLUMN instruction_revision integer NOT NULL DEFAULT 0;
CREATE TABLE artifact_versions (
 artifact_id varchar(255) NOT NULL REFERENCES artifacts(id) ON DELETE CASCADE,
 version integer NOT NULL, workspace_id varchar(255) NOT NULL REFERENCES team_workspaces(id),
 node_id varchar(255) NOT NULL, task_id varchar(255), instruction_revision integer NOT NULL DEFAULT 0,
 content_hash varchar(64) NOT NULL, file_size bigint NOT NULL, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(artifact_id,version)
);
CREATE INDEX artifact_versions_task ON artifact_versions(workspace_id,task_id,instruction_revision);
ALTER TABLE artifact_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE artifact_versions FORCE ROW LEVEL SECURITY;
CREATE POLICY artifact_versions_workspace ON artifact_versions USING (workspace_id=current_setting('app.workspace_id',true)) WITH CHECK (workspace_id=current_setting('app.workspace_id',true));
GRANT SELECT,INSERT,DELETE ON artifact_versions TO cowoker_runtime;
-- Legacy node files keep their original ownership. Byte snapshots are materialized on the next write.
