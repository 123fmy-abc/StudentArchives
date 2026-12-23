-- ============================================================
-- V70: 年度成长报告下线公开分享与 PDF/海报能力
-- 报告正文改由大模型直接输出 Markdown 并落库，前端负责渲染样式，
-- 后端不再提供分享链接、访问计数与 PDF/海报下载，相关字段一并移除。
-- ============================================================

ALTER TABLE `annual_growth_reports` DROP INDEX `uk_agr_share_token`;

ALTER TABLE `annual_growth_reports`
    DROP COLUMN `share_token`,
    DROP COLUMN `share_enabled`,
    DROP COLUMN `share_enabled_at`,
    DROP COLUMN `view_count`,
    DROP COLUMN `pdf_download_count`;

ALTER TABLE `annual_growth_reports`
    MODIFY COLUMN `markdown` LONGTEXT NULL COMMENT '报告 Markdown 正文（大模型直接输出，由前端渲染样式）',
    MODIFY COLUMN `report_json` JSON NOT NULL COMMENT '结构化报告内容（概览/模块/数据质量）';
