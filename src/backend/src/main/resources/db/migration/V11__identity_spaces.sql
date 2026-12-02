ALTER TABLE accounts ADD COLUMN enabled boolean NOT NULL DEFAULT true;
-- Historical ADMIN was assigned to the first registrant, not by an operator.
-- Re-provision platform administration explicitly with AUTH_BOOTSTRAP_*.
UPDATE accounts SET role = 'MEMBER';
CREATE UNIQUE INDEX uk_accounts_username_lower ON accounts (lower(username));

CREATE TABLE team_workspaces (
    id varchar(255) PRIMARY KEY,
    name varchar(255) NOT NULL,
    status varchar(255) NOT NULL DEFAULT 'ACTIVE',
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    max_concurrent_tasks integer NOT NULL DEFAULT 3 CHECK (max_concurrent_tasks > 0),
    storage_limit_bytes bigint NOT NULL DEFAULT 1073741824 CHECK (storage_limit_bytes > 0),
    model_token_limit bigint NOT NULL DEFAULT 1000000 CHECK (model_token_limit > 0),
    CONSTRAINT ck_workspace_status CHECK (status IN ('ACTIVE', 'ARCHIVED', 'QUARANTINED'))
);
CREATE TABLE workspace_members (
    id varchar(255) PRIMARY KEY,
    workspace_id varchar(255) NOT NULL REFERENCES team_workspaces(id),
    account_id varchar(255) NOT NULL REFERENCES accounts(id),
    role varchar(255) NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_workspace_member UNIQUE (workspace_id, account_id)
);
CREATE INDEX idx_workspace_members_account ON workspace_members(account_id);
CREATE TABLE password_resets (
    id varchar(255) PRIMARY KEY,
    account_id varchar(255) NOT NULL REFERENCES accounts(id),
    token_hash varchar(128) UNIQUE,
    status varchar(255) NOT NULL DEFAULT 'REQUESTED',
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamp,
    issued_by varchar(255)
);
CREATE INDEX idx_password_resets_account ON password_resets(account_id, status);
CREATE INDEX idx_auth_sessions_account ON auth_sessions(account_id);
-- No members: importing old data must not hand it to a newly registered user.
INSERT INTO team_workspaces(id, name, status) VALUES ('legacy-unassigned', '历史数据（待管理员认领）', 'QUARANTINED');
-- Existing login identities receive an empty personal space, never historical records.
INSERT INTO team_workspaces(id, name, status)
SELECT 'personal-' || id, LEFT(name, 220) || '的个人空间', 'ACTIVE'
FROM accounts WHERE password_hash IS NOT NULL;
INSERT INTO workspace_members(id, workspace_id, account_id, role)
SELECT 'personal-owner-' || id, 'personal-' || id, id, 'OWNER'
FROM accounts WHERE password_hash IS NOT NULL;
