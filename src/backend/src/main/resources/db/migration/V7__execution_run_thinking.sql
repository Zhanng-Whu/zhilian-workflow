ALTER TABLE execution_runs
    ADD COLUMN thinking_content text;

ALTER TABLE execution_runs
    ADD COLUMN thinking_updated_at timestamp;
