ALTER TABLE messages
    ADD COLUMN IF NOT EXISTS execution_required boolean NOT NULL DEFAULT false;

UPDATE messages m
SET execution_required = true
FROM nodes n
WHERE m.to_node_id = n.id
  AND n.type = 'AI'
  AND m.processed = false
  AND (
      m.requires_response = true
      OR COALESCE(m.intent, 'LEGACY_CHAT') IN (
          'LEGACY_CHAT', 'TASK_ASSIGNMENT', 'QUESTION', 'QUESTION_ANSWER',
          'RESULT_SUBMISSION', 'BLOCKER', 'APPROVAL_RESULT', 'WAIT_DEADLINE',
          'SYSTEM_ERROR', 'HUMAN_INPUT_RESPONSE', 'PERMISSION_RESULT',
          'HUMAN_ACTION_RESULT'
      )
  );

CREATE INDEX IF NOT EXISTS idx_messages_execution_pending
    ON messages (to_node_id, execution_required, processed, created_at);

CREATE TABLE human_requests (
    id varchar(255) PRIMARY KEY,
    task_id varchar(255) NOT NULL,
    assignment_id varchar(255),
    requester_node_id varchar(255) NOT NULL,
    target_human_node_id varchar(255),
    assignee_account_id varchar(255) NOT NULL,
    request_message_id varchar(255) NOT NULL,
    response_message_id varchar(255),
    type varchar(50) NOT NULL,
    status varchar(30) NOT NULL,
    title varchar(300) NOT NULL,
    description varchar(4000) NOT NULL,
    response_schema_json text,
    response_content varchar(4000),
    credential_ref varchar(500),
    attachments_json text,
    resume_instruction varchar(1000),
    deadline_at timestamp,
    created_at timestamp NOT NULL,
    updated_at timestamp NOT NULL,
    responded_at timestamp,
    version bigint NOT NULL DEFAULT 0
);

CREATE INDEX idx_human_requests_account_status
    ON human_requests (assignee_account_id, status, created_at DESC);
CREATE INDEX idx_human_requests_human_status
    ON human_requests (target_human_node_id, status, created_at DESC);
CREATE INDEX idx_human_requests_task_status
    ON human_requests (task_id, status, created_at DESC);
