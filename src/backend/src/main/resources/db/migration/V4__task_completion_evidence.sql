ALTER TABLE work_tasks ADD COLUMN IF NOT EXISTS completion_evidence_json text;
ALTER TABLE work_tasks ADD COLUMN IF NOT EXISTS completion_artifacts varchar(4000);
ALTER TABLE work_tasks ADD COLUMN IF NOT EXISTS remaining_risks_json text;
