ALTER TABLE team_workspaces ADD COLUMN created_by_account_id varchar(255) REFERENCES accounts(id);
ALTER TABLE team_workspaces ADD COLUMN creation_source varchar(40) NOT NULL DEFAULT 'LEGACY_UNKNOWN';
ALTER TABLE team_workspaces ADD COLUMN create_request_id varchar(100);
ALTER TABLE team_workspaces ADD COLUMN creation_request_hash varchar(64);
ALTER TABLE team_workspaces ADD COLUMN description varchar(2000);
ALTER TABLE team_workspaces ADD COLUMN icon_url varchar(1000);
ALTER TABLE team_workspaces ADD COLUMN updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE team_workspaces ADD COLUMN archived_at timestamp;
ALTER TABLE team_workspaces ADD COLUMN archived_by varchar(255);
-- Only the deterministic V11 personal-space ID plus its original owner relation is evidence.
UPDATE team_workspaces w SET created_by_account_id=a.id,creation_source='AUTO_PERSONAL'
FROM accounts a WHERE w.id='personal-' || a.id
AND EXISTS(SELECT 1 FROM workspace_members m WHERE m.workspace_id=w.id AND m.account_id=a.id AND m.role='OWNER');
ALTER TABLE team_workspaces ADD CONSTRAINT ck_workspace_creation_source CHECK (
    creation_source IN ('USER','AUTO_PERSONAL','LEGACY_UNKNOWN') AND
    (creation_source='LEGACY_UNKNOWN' OR created_by_account_id IS NOT NULL));
CREATE UNIQUE INDEX uk_workspace_creation_request ON team_workspaces(created_by_account_id,create_request_id)
WHERE create_request_id IS NOT NULL;
CREATE FUNCTION preserve_organization_creator() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
  IF NEW.created_by_account_id IS DISTINCT FROM OLD.created_by_account_id OR NEW.creation_source IS DISTINCT FROM OLD.creation_source THEN
    RAISE EXCEPTION 'Organization creator and creation source are immutable' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER immutable_organization_creator BEFORE UPDATE ON team_workspaces FOR EACH ROW EXECUTE FUNCTION preserve_organization_creator();

CREATE TABLE organization_boards (
    workspace_id varchar(255) PRIMARY KEY REFERENCES team_workspaces(id) ON DELETE CASCADE,
    revision bigint NOT NULL DEFAULT 0,
    layout_json text NOT NULL DEFAULT '{"groups":[],"memberships":{},"edgeHandles":{}}',
    updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by varchar(255)
);
INSERT INTO organization_boards(workspace_id) SELECT id FROM team_workspaces;
ALTER TABLE organization_boards ENABLE ROW LEVEL SECURITY;
ALTER TABLE organization_boards FORCE ROW LEVEL SECURITY;
CREATE POLICY workspace_boundary ON organization_boards TO cowoker_runtime
USING (workspace_id=nullif(current_setting('app.workspace_id',true),''))
WITH CHECK (workspace_id=nullif(current_setting('app.workspace_id',true),''));
GRANT SELECT,INSERT,UPDATE ON organization_boards TO cowoker_runtime;
REVOKE DELETE ON organization_boards FROM cowoker_runtime;
-- Creation runs before the HTTP request has selected the new organization. Set the
-- RLS variable only inside this atomic trigger and restore it before returning.
CREATE FUNCTION create_unique_organization_board() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE previous_space text;
BEGIN
  previous_space := current_setting('app.workspace_id',true);
  PERFORM set_config('app.workspace_id',NEW.id,true);
  INSERT INTO organization_boards(workspace_id) VALUES(NEW.id);
  PERFORM set_config('app.workspace_id',coalesce(previous_space,''),true);
  RETURN NEW;
END $$;
CREATE TRIGGER create_unique_board AFTER INSERT ON team_workspaces FOR EACH ROW EXECUTE FUNCTION create_unique_organization_board();

CREATE FUNCTION increment_organization_board_revision() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE target_space text; changed boolean := true;
BEGIN
  IF TG_OP='DELETE' THEN target_space:=OLD.workspace_id; ELSE target_space:=NEW.workspace_id; END IF;
  IF TG_OP='UPDATE' AND TG_TABLE_NAME='nodes' THEN
    changed := ROW(OLD.name,OLD.type,OLD.prompt,OLD.owner_account_id,OLD.department_id,OLD.department_name,OLD.position_x,OLD.position_y,OLD.integration_provider)
      IS DISTINCT FROM ROW(NEW.name,NEW.type,NEW.prompt,NEW.owner_account_id,NEW.department_id,NEW.department_name,NEW.position_x,NEW.position_y,NEW.integration_provider);
  ELSIF TG_OP='UPDATE' AND TG_TABLE_NAME='edges' THEN
    changed := ROW(OLD.source_node_id,OLD.target_node_id) IS DISTINCT FROM ROW(NEW.source_node_id,NEW.target_node_id);
  END IF;
  IF changed THEN UPDATE organization_boards SET revision=revision+1,updated_at=clock_timestamp(),updated_by=NULL WHERE workspace_id=target_space; END IF;
  IF TG_OP='DELETE' THEN RETURN OLD; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER nodes_update_board_revision AFTER INSERT OR UPDATE OR DELETE ON nodes FOR EACH ROW EXECUTE FUNCTION increment_organization_board_revision();
CREATE TRIGGER edges_update_board_revision AFTER INSERT OR UPDATE OR DELETE ON edges FOR EACH ROW EXECUTE FUNCTION increment_organization_board_revision();
