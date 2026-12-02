CREATE TABLE accounts (
    id varchar(255) PRIMARY KEY,
    name varchar(255) NOT NULL,
    email varchar(255),
    username varchar(255) UNIQUE,
    password_hash varchar(512),
    role varchar(255),
    last_login_at timestamp,
    created_at timestamp
);

CREATE TABLE auth_sessions (
    id varchar(255) PRIMARY KEY,
    account_id varchar(255) NOT NULL,
    token_hash varchar(128) NOT NULL UNIQUE,
    expires_at timestamp,
    created_at timestamp,
    last_seen_at timestamp,
    revoked boolean NOT NULL DEFAULT false
);

CREATE TABLE nodes (
    id varchar(255) PRIMARY KEY,
    name varchar(255) NOT NULL,
    type varchar(255) NOT NULL,
    status varchar(255) NOT NULL,
    prompt varchar(4000),
    owner_account_id varchar(255),
    department_id varchar(255),
    department_name varchar(255),
    last_error varchar(2000),
    last_error_at timestamp,
    position_x double precision NOT NULL DEFAULT 100,
    position_y double precision NOT NULL DEFAULT 100,
    created_at timestamp
);

CREATE TABLE edges (
    id varchar(255) PRIMARY KEY,
    source_node_id varchar(255) NOT NULL,
    target_node_id varchar(255) NOT NULL,
    created_at timestamp
);

CREATE TABLE edge_blocks (
    id varchar(255) PRIMARY KEY,
    node_a_id varchar(255) NOT NULL,
    node_b_id varchar(255) NOT NULL,
    created_at timestamp,
    CONSTRAINT uk_edge_blocks_nodes UNIQUE (node_a_id, node_b_id)
);

CREATE TABLE messages (
    id varchar(255) PRIMARY KEY,
    from_node_id varchar(255) NOT NULL,
    to_node_id varchar(255) NOT NULL,
    content varchar(100000),
    task_id varchar(255),
    parent_message_id varchar(255),
    summary varchar(2000),
    message_round integer NOT NULL DEFAULT 0,
    type varchar(255),
    attachments varchar(4000),
    thinking_content varchar(50000),
    processed boolean NOT NULL DEFAULT false,
    created_at timestamp
);

CREATE TABLE artifacts (
    id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL,
    file_name varchar(255) NOT NULL,
    file_type varchar(255),
    source_node_id varchar(255),
    file_size bigint NOT NULL DEFAULT 0,
    version integer NOT NULL DEFAULT 1,
    created_at timestamp,
    updated_at timestamp
);

CREATE TABLE work_tasks (
    id varchar(255) PRIMARY KEY,
    title varchar(500) NOT NULL,
    summary varchar(4000),
    origin_node_id varchar(255),
    current_node_id varchar(255),
    status varchar(255),
    round_count integer NOT NULL DEFAULT 0,
    created_at timestamp,
    updated_at timestamp,
    completed_at timestamp
);

CREATE TABLE memory_facts (
    id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL,
    task_id varchar(255),
    source_message_id varchar(255),
    fact_type varchar(50),
    content varchar(4000),
    weight integer NOT NULL DEFAULT 1,
    created_at timestamp,
    updated_at timestamp
);

CREATE TABLE execution_runs (
    id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL,
    task_id varchar(255),
    trigger_message_id varchar(255),
    context_snapshot_id varchar(255),
    config_version varchar(64),
    round_number integer NOT NULL DEFAULT 0,
    status varchar(50),
    error_message varchar(4000),
    started_at timestamp,
    finished_at timestamp
);

CREATE TABLE context_snapshots (
    id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL,
    task_id varchar(255),
    run_id varchar(255),
    content varchar(1000000),
    message_count integer NOT NULL DEFAULT 0,
    estimated_tokens integer NOT NULL DEFAULT 0,
    created_at timestamp
);

CREATE TABLE outbox_events (
    id varchar(255) PRIMARY KEY,
    aggregate_type varchar(80) NOT NULL,
    aggregate_id varchar(255) NOT NULL,
    event_type varchar(80) NOT NULL,
    payload text NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'PENDING',
    attempts integer NOT NULL DEFAULT 0,
    created_at timestamp NOT NULL,
    published_at timestamp,
    last_error varchar(2000)
);

CREATE TABLE consumed_execution_events (
    event_id varchar(255) PRIMARY KEY,
    node_id varchar(255) NOT NULL,
    status varchar(30) NOT NULL,
    consumer_id varchar(255),
    attempts integer NOT NULL DEFAULT 1,
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    last_error varchar(2000)
);

CREATE TABLE data_migration_markers (
    migration_key varchar(255) PRIMARY KEY,
    completed_at timestamp NOT NULL,
    details varchar(2000)
);

CREATE INDEX idx_messages_target_pending ON messages (to_node_id, processed);
CREATE INDEX idx_messages_task_created ON messages (task_id, created_at);
CREATE INDEX idx_runs_node_started ON execution_runs (node_id, started_at DESC);
CREATE INDEX idx_snapshots_node_created ON context_snapshots (node_id, created_at DESC);
CREATE INDEX idx_outbox_pending ON outbox_events (status, created_at);
CREATE INDEX idx_consumed_status_updated ON consumed_execution_events (status, updated_at);
