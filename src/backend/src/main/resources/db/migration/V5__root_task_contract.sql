ALTER TABLE work_tasks ADD COLUMN IF NOT EXISTS contract_json text;
ALTER TABLE work_tasks ADD COLUMN IF NOT EXISTS coordinator_node_id varchar(255);
