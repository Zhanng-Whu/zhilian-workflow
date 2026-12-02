ALTER TABLE artifacts ADD COLUMN IF NOT EXISTS content_hash varchar(64);
ALTER TABLE artifacts ADD COLUMN IF NOT EXISTS source_content_hash varchar(64);
ALTER TABLE artifacts ADD COLUMN IF NOT EXISTS transform_signature varchar(120);

ALTER TABLE work_tasks ADD COLUMN IF NOT EXISTS completion_delivery_message_id varchar(255);

CREATE INDEX IF NOT EXISTS idx_artifacts_derivation
    ON artifacts (node_id, file_name, source_content_hash, transform_signature);
