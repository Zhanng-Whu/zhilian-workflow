-- Preserve only existing connections' right to use the old workspace assignment.
ALTER TABLE integration_connections ADD COLUMN legacy_workspace_endpoint boolean NOT NULL DEFAULT false;
UPDATE integration_connections SET legacy_workspace_endpoint = true WHERE provider = 'XIAOHONGSHU';
DROP INDEX IF EXISTS uk_workspace_xhs_node;
DROP INDEX IF EXISTS uk_xhs_workspace_connection;
CREATE INDEX ix_xhs_cache_node_queue ON xiaohongshu_cache_entries(node_id, status, cache_type, requested_at);
