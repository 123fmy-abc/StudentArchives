-- ============================================================
-- V64: 输入联想词条表（竞赛库种子 + 全校历史聚合）
-- ============================================================

CREATE TABLE `suggestion_terms` (
    `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `school_id`        BIGINT UNSIGNED NOT NULL COMMENT '学校 ID',
    `category`         VARCHAR(50)     NOT NULL COMMENT '联想分类：competition/company/project/award/certificate/issuing_unit/internship_company/department/activity/organization_unit',
    `term`             VARCHAR(255)    NOT NULL COMMENT '展示词条',
    `normalized_term`  VARCHAR(255)    NOT NULL COMMENT '归一化词条（去空格/全角转半角/小写）',
    `source`           VARCHAR(30)     NOT NULL DEFAULT 'history' COMMENT '来源：competition_library/dictionary/history/manual',
    `usage_count`      INT             NOT NULL DEFAULT 0 COMMENT '使用次数（排序权重）',
    `status`           INT             NOT NULL DEFAULT 1 COMMENT '0=禁用 1=启用',
    `created_at`       TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted_at`       TIMESTAMP       NULL DEFAULT NULL COMMENT '软删除时间',
    `is_deleted_null`  TINYINT(1)      GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, 0, NULL)) STORED NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_st_school_cat_norm` (`school_id`, `category`, `normalized_term`, `is_deleted_null`),
    KEY `idx_st_school_cat_status` (`school_id`, `category`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='输入联想词条表';
