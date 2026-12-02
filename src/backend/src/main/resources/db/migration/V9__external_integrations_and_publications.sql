ALTER TABLE nodes ADD COLUMN IF NOT EXISTS integration_provider varchar(50);

CREATE TABLE integration_connections (
    id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL UNIQUE REFERENCES nodes(id) ON DELETE CASCADE,
    provider varchar(50) NOT NULL,
    auth_status varchar(40) NOT NULL DEFAULT 'UNKNOWN',
    external_account_id varchar(255),
    external_account_name varchar(255),
    last_checked_at timestamp,
    last_authenticated_at timestamp,
    last_error varchar(2000),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    version bigint NOT NULL DEFAULT 0
);

CREATE TABLE publication_drafts (
    id varchar(255) PRIMARY KEY,
    integration_node_id varchar(255) NOT NULL REFERENCES nodes(id) ON DELETE CASCADE,
    requester_node_id varchar(255) NOT NULL REFERENCES nodes(id) ON DELETE CASCADE,
    task_id varchar(255),
    title varchar(200) NOT NULL,
    content text NOT NULL,
    tags_json text,
    visibility varchar(40) NOT NULL DEFAULT 'PUBLIC',
    original_content boolean NOT NULL DEFAULT false,
    schedule_at timestamp,
    status varchar(50) NOT NULL,
    rejection_reason varchar(2000),
    reviewer_account_id varchar(255),
    reviewed_at timestamp,
    external_note_id varchar(255),
    external_note_url varchar(2000),
    last_error varchar(4000),
    snapshot_hash varchar(64) NOT NULL,
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    published_at timestamp,
    version bigint NOT NULL DEFAULT 0
);

CREATE TABLE publication_assets (
    id varchar(255) PRIMARY KEY,
    draft_id varchar(255) NOT NULL REFERENCES publication_drafts(id) ON DELETE CASCADE,
    artifact_id varchar(255) NOT NULL,
    source_node_id varchar(255) NOT NULL,
    file_name varchar(500) NOT NULL,
    content_hash varchar(64) NOT NULL,
    sort_order integer NOT NULL,
    access_token varchar(128) NOT NULL UNIQUE,
    access_expires_at timestamp NOT NULL,
    created_at timestamp NOT NULL
);

CREATE TABLE publication_attempts (
    id varchar(255) PRIMARY KEY,
    draft_id varchar(255) NOT NULL REFERENCES publication_drafts(id) ON DELETE CASCADE,
    idempotency_key varchar(255) NOT NULL UNIQUE,
    status varchar(40) NOT NULL,
    response_summary varchar(4000),
    created_at timestamp NOT NULL,
    finished_at timestamp
);

CREATE TABLE xiaohongshu_reply_drafts (
    id varchar(255) PRIMARY KEY,
    integration_node_id varchar(255) NOT NULL REFERENCES nodes(id) ON DELETE CASCADE,
    requester_node_id varchar(255) NOT NULL REFERENCES nodes(id) ON DELETE CASCADE,
    task_id varchar(255),
    comment_id varchar(255) NOT NULL,
    comment_preview varchar(1000),
    content varchar(2000) NOT NULL,
    status varchar(50) NOT NULL,
    rejection_reason varchar(2000),
    reviewer_account_id varchar(255),
    reviewed_at timestamp,
    last_error varchar(4000),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    version bigint NOT NULL DEFAULT 0
);

CREATE INDEX idx_publication_drafts_node_status
    ON publication_drafts (integration_node_id, status, created_at DESC);
CREATE INDEX idx_publication_assets_draft ON publication_assets (draft_id, sort_order);
CREATE INDEX idx_publication_attempts_draft ON publication_attempts (draft_id, created_at DESC);
CREATE INDEX idx_xhs_reply_drafts_node_status
    ON xiaohongshu_reply_drafts (integration_node_id, status, created_at DESC);
