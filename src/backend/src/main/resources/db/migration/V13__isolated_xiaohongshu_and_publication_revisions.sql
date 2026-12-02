-- Existing quarantined data stays owned by the explicit legacy workspace.
ALTER TABLE integration_connections ADD COLUMN account_generation bigint NOT NULL DEFAULT 1;
CREATE UNIQUE INDEX uk_xhs_workspace_connection ON integration_connections(workspace_id, provider) WHERE provider = 'XIAOHONGSHU';
ALTER TABLE publication_drafts ADD COLUMN target_connection_id varchar(255);
ALTER TABLE publication_drafts ADD COLUMN target_account_id varchar(255);
ALTER TABLE publication_drafts ADD COLUMN target_account_generation bigint NOT NULL DEFAULT 0;
ALTER TABLE publication_drafts ADD COLUMN revision integer NOT NULL DEFAULT 1;
ALTER TABLE publication_drafts ADD COLUMN history_json text NOT NULL DEFAULT '[]';
ALTER TABLE publication_drafts ADD COLUMN schedule_timezone varchar(255) NOT NULL DEFAULT 'Asia/Shanghai';
UPDATE publication_drafts SET history_json = jsonb_build_array(jsonb_build_object(
    'action','LEGACY_STATE','revision',1,'actorAccountId',reviewer_account_id,
    'at',coalesce(reviewed_at,created_at),'reason',coalesce(rejection_reason,last_error,'历史审核状态'),
    'status',status,'title',title,'content',content,'scheduleAt',schedule_at,
    'scheduleTimezone','Asia/Shanghai'))::text;
-- Old SCHEDULED values were already submitted to the remote service. Never enqueue them locally.
UPDATE publication_drafts SET status = 'NEEDS_RECONCILIATION', last_error = '历史发布尝试需人工核对，不能自动再次提交' WHERE status IN ('PUBLISHING', 'SCHEDULED', 'APPROVED');
ALTER TABLE publication_assets ADD COLUMN snapshot_bytes bytea;
ALTER TABLE publication_assets ADD COLUMN revision integer NOT NULL DEFAULT 1;
ALTER TABLE xiaohongshu_reply_drafts ADD COLUMN target_connection_id varchar(255);
ALTER TABLE xiaohongshu_reply_drafts ADD COLUMN target_account_id varchar(255);
ALTER TABLE xiaohongshu_reply_drafts ADD COLUMN target_account_generation bigint NOT NULL DEFAULT 0;
ALTER TABLE xiaohongshu_reply_drafts ADD COLUMN revision integer NOT NULL DEFAULT 1;
ALTER TABLE xiaohongshu_reply_drafts ADD COLUMN history_json text NOT NULL DEFAULT '[]';
UPDATE xiaohongshu_reply_drafts SET history_json = jsonb_build_array(jsonb_build_object(
    'action','LEGACY_STATE','revision',1,'actorAccountId',reviewer_account_id,
    'at',coalesce(reviewed_at,created_at),'reason',coalesce(rejection_reason,last_error,'历史审核状态'),
    'status',status,'content',content,'commentId',comment_id))::text;
UPDATE xiaohongshu_reply_drafts SET status = 'NEEDS_RECONCILIATION' , last_error = '历史回复执行结果需人工核对' WHERE status = 'PUBLISHING';
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN request_json text;
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN connection_id varchar(255);
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN account_generation bigint NOT NULL DEFAULT 0;
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN started_at timestamp;
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN queue_millis bigint;
ALTER TABLE xiaohongshu_cache_entries ADD COLUMN remote_millis bigint;
-- Shared-account caches cannot be trusted after installing isolated instances.
DELETE FROM xiaohongshu_cache_entries;
-- All altered tables retain V12 FORCE RLS policies and restricted runtime grants.
