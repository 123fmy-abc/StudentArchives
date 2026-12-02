-- 审核历史快照：记录审核动作发生时申报详情的完整 JSON，供审核记录按当时版本回看。
-- 历史数据为 NULL，前端会回退到当前版本并提示。
ALTER TABLE audit_logs
    ADD COLUMN snapshot_json LONGTEXT NULL COMMENT '审核时申报详情快照(JSON)';
