-- ============================================================
-- V69: 学生年度成长总结报告表
-- 一个学生每个自然年保留一份结构化报告（JSON + Markdown），
-- 支持公开分享链接、访问计数、PDF 下载计数。
-- ============================================================

CREATE TABLE `annual_growth_reports` (
    `id`                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `school_id`           BIGINT UNSIGNED NOT NULL COMMENT '学校 ID',
    `user_id`             BIGINT UNSIGNED NOT NULL COMMENT '学生 ID',
    `report_year`         INT UNSIGNED    NOT NULL COMMENT '报告年份，如 2026',
    `status`              TINYINT         NOT NULL DEFAULT 1 COMMENT '1=已完成 0=生成中 2=生成失败',
    `snapshot_hash`       CHAR(64)        NOT NULL COMMENT '清洗后年度数据快照的 SHA-256',
    `report_json`         JSON            NOT NULL COMMENT '结构化报告内容（概览/模块/AI 叙事/数据质量）',
    `markdown`            LONGTEXT        NULL COMMENT '报告 Markdown 版本',
    `ai_generated`        TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '是否由大模型生成叙事：0=规则兜底 1=AI 生成',
    `ai_model`            VARCHAR(100)    NULL COMMENT '生成叙事所用模型',
    `share_token`         VARCHAR(64)     NULL COMMENT '公开分享令牌（开启分享时生成）',
    `share_enabled`       TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '0=未分享 1=已开启公开分享',
    `share_enabled_at`    DATETIME        NULL COMMENT '最近一次开启分享时间',
    `view_count`          INT UNSIGNED    NOT NULL DEFAULT 0 COMMENT '分享页访问次数',
    `pdf_download_count`  INT UNSIGNED    NOT NULL DEFAULT 0 COMMENT 'PDF 下载次数',
    `generated_at`        DATETIME        NOT NULL COMMENT '报告生成时间',
    `created_at`          TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`          TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted_at`          TIMESTAMP       NULL DEFAULT NULL COMMENT '软删除时间',
    `is_deleted_null`     TINYINT(1)      GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, 0, NULL)) STORED NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_agr_user_year` (`user_id`, `report_year`, `is_deleted_null`),
    UNIQUE KEY `uk_agr_share_token` (`share_token`),
    KEY `idx_agr_school_year` (`school_id`, `report_year`),
    KEY `idx_agr_user_generated` (`user_id`, `generated_at`),
    CONSTRAINT `fk_agr_school_id` FOREIGN KEY (`school_id`) REFERENCES `schools` (`id`),
    CONSTRAINT `fk_agr_user_id` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生年度成长总结报告表';
