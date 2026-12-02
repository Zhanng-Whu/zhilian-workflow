-- Old cached opaque references cannot prove their original account generation.
-- Only derived reads are invalidated; login state, credentials and drafts remain.
DELETE FROM xiaohongshu_cache_entries
WHERE cache_type IN ('SEARCH', 'PROFILE', 'NOTE_DETAIL', 'NOTE_COMMENTS');
