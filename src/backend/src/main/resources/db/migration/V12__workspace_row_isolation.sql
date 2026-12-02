-- Old rows are quarantined without a member. A controlled administrator must explicitly claim them.
-- Application connections always SET ROLE cowoker_runtime, including in development.
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'cowoker_runtime') THEN
    CREATE ROLE cowoker_runtime NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOBYPASSRLS;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='cowoker_runtime' AND (rolsuper OR rolbypassrls)) THEN
    RAISE EXCEPTION 'cowoker_runtime must not have SUPERUSER or BYPASSRLS';
  END IF;
  EXECUTE format('GRANT cowoker_runtime TO %I', current_user);
END $$;
GRANT USAGE ON SCHEMA public TO cowoker_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO cowoker_runtime;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO cowoker_runtime;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO cowoker_runtime;

ALTER TABLE nodes ADD COLUMN workspace_id varchar(255);
UPDATE nodes SET workspace_id = 'legacy-unassigned';
ALTER TABLE nodes ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE nodes ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE nodes ADD CONSTRAINT fk_nodes_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_nodes_workspace ON nodes(workspace_id);
ALTER TABLE nodes ENABLE ROW LEVEL SECURITY;
ALTER TABLE nodes FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON nodes TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE edges ADD COLUMN workspace_id varchar(255);
UPDATE edges SET workspace_id = 'legacy-unassigned';
ALTER TABLE edges ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE edges ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE edges ADD CONSTRAINT fk_edges_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_edges_workspace ON edges(workspace_id);
ALTER TABLE edges ENABLE ROW LEVEL SECURITY;
ALTER TABLE edges FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON edges TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE edge_blocks ADD COLUMN workspace_id varchar(255);
UPDATE edge_blocks SET workspace_id = 'legacy-unassigned';
ALTER TABLE edge_blocks ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE edge_blocks ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE edge_blocks ADD CONSTRAINT fk_edge_blocks_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_edge_blocks_workspace ON edge_blocks(workspace_id);
ALTER TABLE edge_blocks ENABLE ROW LEVEL SECURITY;
ALTER TABLE edge_blocks FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON edge_blocks TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE messages ADD COLUMN workspace_id varchar(255);
UPDATE messages SET workspace_id = 'legacy-unassigned';
ALTER TABLE messages ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE messages ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE messages ADD CONSTRAINT fk_messages_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_messages_workspace ON messages(workspace_id);
ALTER TABLE messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE messages FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON messages TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE artifacts ADD COLUMN workspace_id varchar(255);
UPDATE artifacts SET workspace_id = 'legacy-unassigned';
ALTER TABLE artifacts ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE artifacts ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE artifacts ADD CONSTRAINT fk_artifacts_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_artifacts_workspace ON artifacts(workspace_id);
ALTER TABLE artifacts ENABLE ROW LEVEL SECURITY;
ALTER TABLE artifacts FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON artifacts TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE work_tasks ADD COLUMN workspace_id varchar(255);
UPDATE work_tasks SET workspace_id = 'legacy-unassigned';
ALTER TABLE work_tasks ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE work_tasks ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE work_tasks ADD CONSTRAINT fk_work_tasks_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_work_tasks_workspace ON work_tasks(workspace_id);
ALTER TABLE work_tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_tasks FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON work_tasks TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE memory_facts ADD COLUMN workspace_id varchar(255);
UPDATE memory_facts SET workspace_id = 'legacy-unassigned';
ALTER TABLE memory_facts ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE memory_facts ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE memory_facts ADD CONSTRAINT fk_memory_facts_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_memory_facts_workspace ON memory_facts(workspace_id);
ALTER TABLE memory_facts ENABLE ROW LEVEL SECURITY;
ALTER TABLE memory_facts FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON memory_facts TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE execution_runs ADD COLUMN workspace_id varchar(255);
UPDATE execution_runs SET workspace_id = 'legacy-unassigned';
ALTER TABLE execution_runs ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE execution_runs ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE execution_runs ADD CONSTRAINT fk_execution_runs_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_execution_runs_workspace ON execution_runs(workspace_id);
ALTER TABLE execution_runs ENABLE ROW LEVEL SECURITY;
ALTER TABLE execution_runs FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON execution_runs TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE context_snapshots ADD COLUMN workspace_id varchar(255);
UPDATE context_snapshots SET workspace_id = 'legacy-unassigned';
ALTER TABLE context_snapshots ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE context_snapshots ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE context_snapshots ADD CONSTRAINT fk_context_snapshots_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_context_snapshots_workspace ON context_snapshots(workspace_id);
ALTER TABLE context_snapshots ENABLE ROW LEVEL SECURITY;
ALTER TABLE context_snapshots FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON context_snapshots TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE outbox_events ADD COLUMN workspace_id varchar(255);
UPDATE outbox_events SET workspace_id = 'legacy-unassigned';
ALTER TABLE outbox_events ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE outbox_events ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE outbox_events ADD CONSTRAINT fk_outbox_events_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_outbox_events_workspace ON outbox_events(workspace_id);
ALTER TABLE outbox_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE outbox_events FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON outbox_events TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE consumed_execution_events ADD COLUMN workspace_id varchar(255);
UPDATE consumed_execution_events SET workspace_id = 'legacy-unassigned';
ALTER TABLE consumed_execution_events ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE consumed_execution_events ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE consumed_execution_events ADD CONSTRAINT fk_consumed_execution_events_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_consumed_execution_events_workspace ON consumed_execution_events(workspace_id);
ALTER TABLE consumed_execution_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE consumed_execution_events FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON consumed_execution_events TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE task_assignments ADD COLUMN workspace_id varchar(255);
UPDATE task_assignments SET workspace_id = 'legacy-unassigned';
ALTER TABLE task_assignments ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE task_assignments ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE task_assignments ADD CONSTRAINT fk_task_assignments_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_task_assignments_workspace ON task_assignments(workspace_id);
ALTER TABLE task_assignments ENABLE ROW LEVEL SECURITY;
ALTER TABLE task_assignments FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON task_assignments TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE task_waits ADD COLUMN workspace_id varchar(255);
UPDATE task_waits SET workspace_id = 'legacy-unassigned';
ALTER TABLE task_waits ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE task_waits ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE task_waits ADD CONSTRAINT fk_task_waits_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_task_waits_workspace ON task_waits(workspace_id);
ALTER TABLE task_waits ENABLE ROW LEVEL SECURITY;
ALTER TABLE task_waits FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON task_waits TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE human_requests ADD COLUMN workspace_id varchar(255);
UPDATE human_requests SET workspace_id = 'legacy-unassigned';
ALTER TABLE human_requests ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE human_requests ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE human_requests ADD CONSTRAINT fk_human_requests_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_human_requests_workspace ON human_requests(workspace_id);
ALTER TABLE human_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE human_requests FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON human_requests TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE integration_connections ADD COLUMN workspace_id varchar(255);
UPDATE integration_connections SET workspace_id = 'legacy-unassigned';
ALTER TABLE integration_connections ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE integration_connections ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE integration_connections ADD CONSTRAINT fk_integration_connections_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_integration_connections_workspace ON integration_connections(workspace_id);
ALTER TABLE integration_connections ENABLE ROW LEVEL SECURITY;
ALTER TABLE integration_connections FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON integration_connections TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE publication_drafts ADD COLUMN workspace_id varchar(255);
UPDATE publication_drafts SET workspace_id = 'legacy-unassigned';
ALTER TABLE publication_drafts ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE publication_drafts ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE publication_drafts ADD CONSTRAINT fk_publication_drafts_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_publication_drafts_workspace ON publication_drafts(workspace_id);
ALTER TABLE publication_drafts ENABLE ROW LEVEL SECURITY;
ALTER TABLE publication_drafts FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON publication_drafts TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE publication_assets ADD COLUMN workspace_id varchar(255);
UPDATE publication_assets SET workspace_id = 'legacy-unassigned';
ALTER TABLE publication_assets ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE publication_assets ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE publication_assets ADD CONSTRAINT fk_publication_assets_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_publication_assets_workspace ON publication_assets(workspace_id);
ALTER TABLE publication_assets ENABLE ROW LEVEL SECURITY;
ALTER TABLE publication_assets FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON publication_assets TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE publication_attempts ADD COLUMN workspace_id varchar(255);
UPDATE publication_attempts SET workspace_id = 'legacy-unassigned';
ALTER TABLE publication_attempts ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE publication_attempts ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE publication_attempts ADD CONSTRAINT fk_publication_attempts_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_publication_attempts_workspace ON publication_attempts(workspace_id);
ALTER TABLE publication_attempts ENABLE ROW LEVEL SECURITY;
ALTER TABLE publication_attempts FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON publication_attempts TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE xiaohongshu_reply_drafts ADD COLUMN workspace_id varchar(255);
UPDATE xiaohongshu_reply_drafts SET workspace_id = 'legacy-unassigned';
ALTER TABLE xiaohongshu_reply_drafts ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE xiaohongshu_reply_drafts ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE xiaohongshu_reply_drafts ADD CONSTRAINT fk_xiaohongshu_reply_drafts_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_xiaohongshu_reply_drafts_workspace ON xiaohongshu_reply_drafts(workspace_id);
ALTER TABLE xiaohongshu_reply_drafts ENABLE ROW LEVEL SECURITY;
ALTER TABLE xiaohongshu_reply_drafts FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON xiaohongshu_reply_drafts TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

ALTER TABLE xiaohongshu_cache_entries ADD COLUMN workspace_id varchar(255);
UPDATE xiaohongshu_cache_entries SET workspace_id = 'legacy-unassigned';
ALTER TABLE xiaohongshu_cache_entries ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE xiaohongshu_cache_entries ALTER COLUMN workspace_id SET DEFAULT nullif(current_setting('app.workspace_id', true), '');
ALTER TABLE xiaohongshu_cache_entries ADD CONSTRAINT fk_xiaohongshu_cache_entries_workspace FOREIGN KEY (workspace_id) REFERENCES team_workspaces(id);
CREATE INDEX idx_xiaohongshu_cache_entries_workspace ON xiaohongshu_cache_entries(workspace_id);
ALTER TABLE xiaohongshu_cache_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE xiaohongshu_cache_entries FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON xiaohongshu_cache_entries TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));

-- Scope validation also applies to foreign IDs supplied in JSON. Existing dangling historical
-- references remain intact; every new/changed relationship must point to a visible resource.
CREATE FUNCTION check_workspace_references() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE field_name text; target_table text; resource_id text; found boolean; i integer := 0;
BEGIN
  WHILE i < TG_NARGS LOOP
    field_name := TG_ARGV[i]; target_table := TG_ARGV[i+1];
    resource_id := to_jsonb(NEW)->>field_name;
    IF resource_id IS NOT NULL AND resource_id <> ''
       AND (TG_OP = 'INSERT' OR (to_jsonb(OLD)->>field_name) IS DISTINCT FROM resource_id) THEN
      EXECUTE format('SELECT EXISTS(SELECT 1 FROM %I WHERE id=$1 AND workspace_id=$2)', target_table)
        INTO found USING resource_id, NEW.workspace_id;
      IF NOT found THEN RAISE EXCEPTION 'Referenced resource is unavailable in this workspace' USING ERRCODE='23514'; END IF;
    END IF;
    i := i + 2;
  END LOOP;
  RETURN NEW;
END $$;

CREATE TRIGGER check_edges_references BEFORE INSERT OR UPDATE ON edges FOR EACH ROW EXECUTE FUNCTION check_workspace_references('source_node_id', 'nodes', 'target_node_id', 'nodes');
CREATE TRIGGER check_edge_blocks_references BEFORE INSERT OR UPDATE ON edge_blocks FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_a_id', 'nodes', 'node_b_id', 'nodes');
CREATE TRIGGER check_messages_references BEFORE INSERT OR UPDATE ON messages FOR EACH ROW EXECUTE FUNCTION check_workspace_references('from_node_id', 'nodes', 'to_node_id', 'nodes', 'task_id', 'work_tasks', 'parent_message_id', 'messages', 'assignment_id', 'task_assignments');
CREATE TRIGGER check_artifacts_references BEFORE INSERT OR UPDATE ON artifacts FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes', 'source_node_id', 'nodes');
CREATE TRIGGER check_work_tasks_references BEFORE INSERT OR UPDATE ON work_tasks FOR EACH ROW EXECUTE FUNCTION check_workspace_references('origin_node_id', 'nodes', 'current_node_id', 'nodes', 'coordinator_node_id', 'nodes');
CREATE TRIGGER check_memory_facts_references BEFORE INSERT OR UPDATE ON memory_facts FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes', 'task_id', 'work_tasks', 'source_message_id', 'messages');
CREATE TRIGGER check_execution_runs_references BEFORE INSERT OR UPDATE ON execution_runs FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes', 'task_id', 'work_tasks', 'trigger_message_id', 'messages');
CREATE TRIGGER check_context_snapshots_references BEFORE INSERT OR UPDATE ON context_snapshots FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes', 'task_id', 'work_tasks');
CREATE TRIGGER check_outbox_events_references BEFORE INSERT OR UPDATE ON outbox_events FOR EACH ROW EXECUTE FUNCTION check_workspace_references('aggregate_id', 'nodes');
CREATE TRIGGER check_consumed_execution_events_references BEFORE INSERT OR UPDATE ON consumed_execution_events FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes');
CREATE TRIGGER check_task_assignments_references BEFORE INSERT OR UPDATE ON task_assignments FOR EACH ROW EXECUTE FUNCTION check_workspace_references('task_id', 'work_tasks', 'assigner_node_id', 'nodes', 'assignee_node_id', 'nodes', 'parent_assignment_id', 'task_assignments');
CREATE TRIGGER check_task_waits_references BEFORE INSERT OR UPDATE ON task_waits FOR EACH ROW EXECUTE FUNCTION check_workspace_references('task_id', 'work_tasks', 'node_id', 'nodes', 'assignment_id', 'task_assignments');
CREATE TRIGGER check_human_requests_references BEFORE INSERT OR UPDATE ON human_requests FOR EACH ROW EXECUTE FUNCTION check_workspace_references('task_id', 'work_tasks', 'requester_node_id', 'nodes', 'target_human_node_id', 'nodes', 'request_message_id', 'messages');
CREATE TRIGGER check_integration_connections_references BEFORE INSERT OR UPDATE ON integration_connections FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes');
CREATE TRIGGER check_publication_drafts_references BEFORE INSERT OR UPDATE ON publication_drafts FOR EACH ROW EXECUTE FUNCTION check_workspace_references('integration_node_id', 'nodes', 'requester_node_id', 'nodes', 'task_id', 'work_tasks');
CREATE TRIGGER check_publication_assets_references BEFORE INSERT OR UPDATE ON publication_assets FOR EACH ROW EXECUTE FUNCTION check_workspace_references('draft_id', 'publication_drafts', 'source_node_id', 'nodes');
CREATE TRIGGER check_publication_attempts_references BEFORE INSERT OR UPDATE ON publication_attempts FOR EACH ROW EXECUTE FUNCTION check_workspace_references('draft_id', 'publication_drafts');
CREATE TRIGGER check_xiaohongshu_reply_drafts_references BEFORE INSERT OR UPDATE ON xiaohongshu_reply_drafts FOR EACH ROW EXECUTE FUNCTION check_workspace_references('integration_node_id', 'nodes', 'requester_node_id', 'nodes', 'task_id', 'work_tasks');
CREATE TRIGGER check_xiaohongshu_cache_entries_references BEFORE INSERT OR UPDATE ON xiaohongshu_cache_entries FOR EACH ROW EXECUTE FUNCTION check_workspace_references('node_id', 'nodes');

-- Concurrent creation must not create two connections for a space.
CREATE UNIQUE INDEX uk_workspace_xhs_node ON nodes(workspace_id)
 WHERE type='INTEGRATION' AND integration_provider='XIAOHONGSHU';

CREATE TABLE workspace_resource_usage (
 workspace_id varchar(255) PRIMARY KEY REFERENCES team_workspaces(id),
 reserved_model_tokens bigint NOT NULL DEFAULT 0 CHECK(reserved_model_tokens >= 0),
 completed_model_tokens bigint NOT NULL DEFAULT 0 CHECK(completed_model_tokens >= 0),
 updated_at timestamp NOT NULL DEFAULT now()
);
ALTER TABLE workspace_resource_usage ENABLE ROW LEVEL SECURITY;
ALTER TABLE workspace_resource_usage FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON workspace_resource_usage TO cowoker_runtime
 USING (workspace_id = nullif(current_setting('app.workspace_id', true), ''))
 WITH CHECK (workspace_id = nullif(current_setting('app.workspace_id', true), ''));
GRANT SELECT, INSERT, UPDATE, DELETE ON workspace_resource_usage TO cowoker_runtime;

-- Historical owners remain recorded, but all new ownership and membership changes obey this FK.
ALTER TABLE nodes ADD CONSTRAINT fk_node_workspace_owner FOREIGN KEY (workspace_id, owner_account_id)
 REFERENCES workspace_members(workspace_id, account_id) NOT VALID;
