CREATE TABLE xiaohongshu_cache_entries (
    id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL REFERENCES nodes(id) ON DELETE CASCADE,
    cache_type varchar(40) NOT NULL,
    cache_key varchar(500) NOT NULL,
    payload_json text,
    status varchar(30) NOT NULL,
    priority integer NOT NULL DEFAULT 0,
    requested_at timestamp,
    synced_at timestamp,
    next_refresh_at timestamp,
    last_error varchar(4000),
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT uk_xhs_cache_node_type_key UNIQUE (node_id, cache_type, cache_key)
);

CREATE INDEX idx_xhs_cache_work
    ON xiaohongshu_cache_entries (status, priority DESC, requested_at);
CREATE INDEX idx_xhs_cache_refresh
    ON xiaohongshu_cache_entries (cache_type, status, next_refresh_at);
