CREATE TABLE IF NOT EXISTS task_waits (
    id varchar(255) PRIMARY KEY,
    task_id varchar(255) NOT NULL,
    node_id varchar(255) NOT NULL,
    assignment_id varchar(255),
    wait_for_json varchar(12000),
    wake_on_json varchar(2000),
    reason varchar(500) NOT NULL,
    deadline_at timestamp,
    status varchar(30) NOT NULL,
    created_at timestamp,
    updated_at timestamp,
    woken_at timestamp
);

CREATE INDEX IF NOT EXISTS idx_task_waits_active
    ON task_waits (task_id, node_id, status);
CREATE INDEX IF NOT EXISTS idx_task_waits_deadline
    ON task_waits (status, deadline_at);
