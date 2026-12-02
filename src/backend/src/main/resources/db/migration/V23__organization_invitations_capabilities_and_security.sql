ALTER TABLE workspace_members DROP CONSTRAINT workspace_members_role_check;
ALTER TABLE workspace_members ADD CONSTRAINT workspace_members_role_check CHECK(role IN ('OWNER','ADMIN','MEMBER','READER'));
ALTER TABLE workspace_members ADD COLUMN capabilities_json text;
ALTER TABLE workspace_members ADD COLUMN updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP;
CREATE TABLE workspace_invitations (
    id varchar(255) PRIMARY KEY,
    workspace_id varchar(255) NOT NULL REFERENCES team_workspaces(id),
    inviter_account_id varchar(255) NOT NULL REFERENCES accounts(id),
    target_account_id varchar(255) NOT NULL REFERENCES accounts(id),
    role varchar(40) NOT NULL CHECK(role IN ('OWNER','ADMIN','MEMBER','READER')),
    capabilities_json text,
    request_id varchar(100),
    status varchar(30) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','ACCEPTED','DECLINED','EXPIRED','REVOKED')),
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamp NOT NULL,
    responded_at timestamp
);
CREATE UNIQUE INDEX uk_pending_workspace_invitation ON workspace_invitations(workspace_id,target_account_id) WHERE status='PENDING';
CREATE UNIQUE INDEX uk_workspace_invitation_request ON workspace_invitations(workspace_id,inviter_account_id,request_id) WHERE request_id IS NOT NULL;
CREATE INDEX idx_workspace_invitation_inbox ON workspace_invitations(target_account_id,status,created_at);
-- Invitations are part of the identity control plane: a target must read/accept
-- them before it has any tenant membership. Services explicitly verify target/manager.

CREATE TABLE identity_audit_events (
    id varchar(255) PRIMARY KEY,
    organization_id varchar(255) REFERENCES team_workspaces(id),
    actor_account_id varchar(255) REFERENCES accounts(id),
    subject_account_id varchar(255) REFERENCES accounts(id),
    action varchar(100) NOT NULL,
    target_type varchar(80),
    target_id varchar(255),
    details_json text NOT NULL DEFAULT '{}',
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_org_audit_time ON identity_audit_events(organization_id,created_at DESC);
CREATE INDEX idx_account_audit_time ON identity_audit_events(subject_account_id,created_at DESC);
GRANT SELECT,INSERT ON identity_audit_events TO cowoker_runtime;
REVOKE UPDATE,DELETE ON identity_audit_events FROM cowoker_runtime;
ALTER TABLE auth_sessions ADD COLUMN device_name varchar(200);
ALTER TABLE auth_sessions ADD COLUMN user_agent varchar(512);
ALTER TABLE auth_sessions ADD COLUMN remote_address varchar(100);
ALTER TABLE auth_sessions ADD COLUMN reauthenticated_at timestamp;
ALTER TABLE accounts ADD COLUMN disabled_at timestamp;
ALTER TABLE accounts ADD COLUMN restored_at timestamp;
-- Permissions are part of the authoritative board snapshot. Invitations can be
-- accepted from the global inbox, so preserve/restore the request's RLS scope.
CREATE FUNCTION membership_changes_board_revision() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target_space text; previous_space text;
BEGIN
  IF TG_OP='UPDATE' AND ROW(OLD.role,OLD.capabilities_json) IS NOT DISTINCT FROM ROW(NEW.role,NEW.capabilities_json) THEN RETURN NEW; END IF;
  IF TG_OP='DELETE' THEN target_space:=OLD.workspace_id; ELSE target_space:=NEW.workspace_id; END IF;
  previous_space:=current_setting('app.workspace_id',true);
  PERFORM set_config('app.workspace_id',target_space,true);
  UPDATE organization_boards SET revision=revision+1,updated_at=clock_timestamp(),updated_by=NULL WHERE workspace_id=target_space;
  PERFORM set_config('app.workspace_id',coalesce(previous_space,''),true);
  IF TG_OP='DELETE' THEN RETURN OLD; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER members_update_board_revision AFTER INSERT OR UPDATE OR DELETE ON workspace_members FOR EACH ROW EXECUTE FUNCTION membership_changes_board_revision();
