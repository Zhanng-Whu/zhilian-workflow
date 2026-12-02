CREATE INDEX IF NOT EXISTS idx_messages_pending_approval_page
    ON messages (workspace_id, to_node_id, (COALESCE(created_at, TIMESTAMP '1970-01-01 00:00:00')), id)
    WHERE type = 'APPROVAL_REQUEST' AND processed = false;
