-- Draft timestamps are NOT NULL in the schema. No history is removed.
CREATE INDEX idx_publication_node_browse ON publication_drafts
 (workspace_id,integration_node_id,created_at DESC,id DESC);
CREATE INDEX idx_publication_node_status_browse ON publication_drafts
 (workspace_id,integration_node_id,status,created_at DESC,id DESC);
CREATE INDEX idx_reply_node_browse ON xiaohongshu_reply_drafts
 (workspace_id,integration_node_id,created_at DESC,id DESC);
CREATE INDEX idx_reply_node_status_browse ON xiaohongshu_reply_drafts
 (workspace_id,integration_node_id,status,created_at DESC,id DESC);
CREATE INDEX idx_publication_assets_page ON publication_assets(workspace_id,draft_id,revision,sort_order);
