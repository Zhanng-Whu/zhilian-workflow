ALTER TABLE nodes ALTER COLUMN prompt TYPE text;

ALTER TABLE messages ADD COLUMN IF NOT EXISTS intent varchar(80);
ALTER TABLE messages ADD COLUMN IF NOT EXISTS assignment_id varchar(255);
ALTER TABLE messages ADD COLUMN IF NOT EXISTS requires_response boolean NOT NULL DEFAULT false;
ALTER TABLE messages ADD COLUMN IF NOT EXISTS structured_payload text;

UPDATE messages SET intent = 'LEGACY_CHAT' WHERE intent IS NULL;

CREATE TABLE IF NOT EXISTS task_assignments (
    id varchar(255) PRIMARY KEY,
    task_id varchar(255) NOT NULL,
    parent_assignment_id varchar(255),
    assigner_node_id varchar(255) NOT NULL,
    assignee_node_id varchar(255) NOT NULL,
    objective varchar(2000) NOT NULL,
    contract_json varchar(12000),
    status varchar(80) NOT NULL,
    created_at timestamp,
    updated_at timestamp,
    completed_at timestamp
);

CREATE INDEX IF NOT EXISTS idx_messages_assignment_created ON messages (assignment_id, created_at);
CREATE INDEX IF NOT EXISTS idx_assignments_task_status ON task_assignments (task_id, status);
CREATE INDEX IF NOT EXISTS idx_assignments_assignee_status ON task_assignments (assignee_node_id, status);
