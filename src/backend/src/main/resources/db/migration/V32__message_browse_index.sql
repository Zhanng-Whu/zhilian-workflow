-- Unknown legacy timestamps remain readable and sort before dated messages.
-- The id tie-breaker prevents gaps when multiple messages share a timestamp.
CREATE INDEX IF NOT EXISTS idx_messages_workspace_browse
    ON messages (workspace_id, (COALESCE(created_at, TIMESTAMP '1970-01-01 00:00:00')) DESC, id DESC);
