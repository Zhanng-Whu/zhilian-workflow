ALTER TABLE xiaohongshu_cache_entries ADD COLUMN consecutive_failures integer NOT NULL DEFAULT 0;
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN retry_pending boolean NOT NULL DEFAULT false;
CREATE INDEX idx_xhs_cache_retry_due ON xiaohongshu_cache_entries(workspace_id, node_id, next_refresh_at)
    WHERE status = 'ERROR' AND retry_pending = true;
