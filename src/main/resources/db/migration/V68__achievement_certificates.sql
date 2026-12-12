-- ============================================================
-- V68: 成果墙证书集合表
-- 成果墙不再复用 archives：证书先手动上传入墙，申报时在「佐证资料」处
-- 点「从成果墙选择」带出证书信息与文件；本表不记录申报使用状态。
-- ============================================================

CREATE TABLE `achievement_certificates` (
    `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `school_id`        BIGINT UNSIGNED NOT NULL COMMENT '学校 ID',
    `user_id`          BIGINT UNSIGNED NOT NULL COMMENT '所属学生 ID',
    `title`            VARCHAR(200)    NOT NULL COMMENT '证书名称',
    `category`         VARCHAR(32)     NOT NULL DEFAULT 'honor' COMMENT '成果墙分类：honor/contest/research/completion/practice/other',
    `event_at`         DATE            NULL COMMENT '获得/颁发时间',
    `semester_id`      BIGINT UNSIGNED NULL COMMENT '学期 ID（按获得时间归集，可为空）',
    `issuer`           VARCHAR(200)    NULL COMMENT '颁发单位',
    `certificate_no`   VARCHAR(100)    NULL COMMENT '证书编号',
    `award_level`      VARCHAR(50)     NULL COMMENT '获奖等级（字典 award_level 的 code）',
    `participant_role` VARCHAR(50)     NULL COMMENT '个人角色（字典 participant_role 的 code）',
    `created_at`       TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted_at`       TIMESTAMP       NULL DEFAULT NULL COMMENT '软删除时间',
    `is_deleted_null`  TINYINT(1)      GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, 0, NULL)) STORED NULL,
    PRIMARY KEY (`id`),
    KEY `idx_ac_user_category` (`user_id`, `category`),
    KEY `idx_ac_user_event` (`user_id`, `event_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='成果墙证书集合表';
