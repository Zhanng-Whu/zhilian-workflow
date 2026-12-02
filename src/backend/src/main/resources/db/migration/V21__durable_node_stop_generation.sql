-- A clean Redis restore must not revive an execution requested before the node was stopped.
ALTER TABLE nodes ADD COLUMN stop_generation BIGINT NOT NULL DEFAULT 0 CHECK (stop_generation >= 0);
