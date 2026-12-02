-- Personal resources have account ownership, independently of organization membership.
-- Access is mediated by personal services; they never inherit workspace_id or a caller's organization scope.
CREATE TABLE personal_profiles (
 account_id varchar(255) PRIMARY KEY REFERENCES accounts(id),
 bio varchar(2000) NOT NULL DEFAULT '', avatar_asset_id varchar(255),
 contact varchar(500) NOT NULL DEFAULT '', contact_visibility varchar(16) NOT NULL DEFAULT 'SELF',
 profile_visibility varchar(16) NOT NULL DEFAULT 'SELF', version bigint NOT NULL DEFAULT 0,
 CHECK (contact_visibility IN ('SELF','FRIENDS','PUBLIC')),
 CHECK (profile_visibility IN ('SELF','FRIENDS','PUBLIC'))
);
CREATE TABLE personal_assets (
 id varchar(255) PRIMARY KEY, owner_account_id varchar(255) NOT NULL REFERENCES accounts(id),
 media_type varchar(40) NOT NULL CHECK(media_type IN ('image/png','image/jpeg')),
 bytes bytea NOT NULL CHECK(octet_length(bytes) BETWEEN 1 AND 5242880),
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(id, owner_account_id)
);
ALTER TABLE personal_profiles ADD CONSTRAINT personal_avatar_owner
 FOREIGN KEY(avatar_asset_id, account_id) REFERENCES personal_assets(id, owner_account_id);
CREATE TABLE personal_friend_requests (
 id varchar(255) PRIMARY KEY, sender_id varchar(255) NOT NULL REFERENCES accounts(id),
 recipient_id varchar(255) NOT NULL REFERENCES accounts(id),
 pair_low varchar(255) NOT NULL, pair_high varchar(255) NOT NULL,
 status varchar(16) NOT NULL DEFAULT 'PENDING',
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, expires_at timestamp NOT NULL,
 updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CHECK(sender_id <> recipient_id), CHECK(pair_low < pair_high),
 CHECK(pair_low=least(sender_id, recipient_id) AND pair_high=greatest(sender_id, recipient_id)),
 CHECK(status IN ('PENDING','ACCEPTED','DECLINED','REVOKED','EXPIRED'))
);
CREATE UNIQUE INDEX personal_friend_pending_pair ON personal_friend_requests(pair_low,pair_high) WHERE status='PENDING';
CREATE INDEX personal_friend_inbox ON personal_friend_requests(recipient_id,status,created_at);
CREATE INDEX personal_friend_rate ON personal_friend_requests(sender_id,created_at);
CREATE TABLE personal_friendships (
 account_low varchar(255) NOT NULL REFERENCES accounts(id), account_high varchar(255) NOT NULL REFERENCES accounts(id),
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(account_low,account_high), CHECK(account_low<account_high)
);
CREATE TABLE personal_blocks (
 actor_id varchar(255) NOT NULL REFERENCES accounts(id), target_id varchar(255) NOT NULL REFERENCES accounts(id),
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(actor_id,target_id), CHECK(actor_id<>target_id)
);
CREATE TABLE personal_notifications (
 id varchar(255) PRIMARY KEY, account_id varchar(255) NOT NULL REFERENCES accounts(id),
 type varchar(50) NOT NULL, resource_id varchar(255), text varchar(500) NOT NULL,
 read_at timestamp, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX personal_notification_inbox ON personal_notifications(account_id,created_at);
CREATE TABLE personal_notification_reads (
 account_id varchar(255) NOT NULL REFERENCES accounts(id), event_id varchar(255) NOT NULL,
 read_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(account_id,event_id)
);
CREATE TABLE personal_pages (
 id varchar(255) PRIMARY KEY, owner_account_id varchar(255) NOT NULL REFERENCES accounts(id),
 request_id varchar(100) NOT NULL, slug varchar(80) NOT NULL UNIQUE,
 title varchar(120) NOT NULL, visibility varchar(16) NOT NULL DEFAULT 'SELF',
 draft_json text NOT NULL DEFAULT '[]', status varchar(16) NOT NULL DEFAULT 'DRAFT',
 version bigint NOT NULL DEFAULT 0, published_version bigint,
 created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(owner_account_id,request_id), UNIQUE(id,owner_account_id),
 CHECK(visibility IN ('SELF','FRIENDS','PUBLIC')),
 CHECK(status IN ('DRAFT','PUBLISHED','ARCHIVED','DELETED')),
 CHECK((status='PUBLISHED')=(published_version IS NOT NULL)),
 CHECK(slug ~ '^[a-z0-9][a-z0-9-]{2,79}$')
);
CREATE TABLE personal_page_snapshots (
 page_id varchar(255) NOT NULL, owner_account_id varchar(255) NOT NULL,
 version bigint NOT NULL, title varchar(120) NOT NULL,
 visibility varchar(16) NOT NULL CHECK(visibility IN ('SELF','FRIENDS','PUBLIC')),
 content_json text NOT NULL, published_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(page_id,version), UNIQUE(page_id,version,owner_account_id),
 FOREIGN KEY(page_id,owner_account_id) REFERENCES personal_pages(id,owner_account_id)
);
ALTER TABLE personal_pages ADD CONSTRAINT personal_page_published_snapshot
 FOREIGN KEY(id,published_version) REFERENCES personal_page_snapshots(page_id,version) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE personal_page_snapshot_assets (
 page_id varchar(255) NOT NULL, version bigint NOT NULL, owner_account_id varchar(255) NOT NULL,
 asset_id varchar(255) NOT NULL, PRIMARY KEY(page_id,version,asset_id),
 FOREIGN KEY(page_id,version,owner_account_id) REFERENCES personal_page_snapshots(page_id,version,owner_account_id),
 FOREIGN KEY(asset_id,owner_account_id) REFERENCES personal_assets(id,owner_account_id)
);
GRANT SELECT,INSERT,UPDATE,DELETE ON personal_notification_reads,personal_profiles,personal_assets,personal_friend_requests,
 personal_friendships,personal_blocks,personal_notifications,personal_pages,personal_page_snapshots,
 personal_page_snapshot_assets TO cowoker_runtime;
-- Published bytes and snapshot content are immutable, including to the application role.
REVOKE UPDATE,DELETE ON personal_page_snapshots,personal_page_snapshot_assets,personal_assets FROM cowoker_runtime;
