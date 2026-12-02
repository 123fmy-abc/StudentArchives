-- ============================================================
-- V63: 教师班级批量通知发送记录（留痕 + 重复发送识别）
-- ============================================================

CREATE TABLE `teacher_notification_records` (
    `id`               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `school_id`        BIGINT UNSIGNED NOT NULL COMMENT '学校 ID',
    `teacher_id`       BIGINT UNSIGNED NOT NULL COMMENT '发送教师 users.id',
    `class_id`         BIGINT UNSIGNED NOT NULL COMMENT '目标班级 classes.id',
    `class_name`       VARCHAR(100)    NULL DEFAULT NULL COMMENT '发送时的班级名称快照',
    `title`            VARCHAR(100)    NOT NULL COMMENT '通知标题',
    `content`          TEXT            NOT NULL COMMENT '通知内容',
    `recipient_count`  INT             NOT NULL DEFAULT 0 COMMENT '实际发送人数（在校且账号正常）',
    `created_at`       TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`       TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted_at`       TIMESTAMP       NULL DEFAULT NULL COMMENT '软删除时间',
    `is_deleted_null`  TINYINT(1)      GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, 0, NULL)) STORED NULL,
    PRIMARY KEY (`id`),
    KEY `idx_tnr_teacher_created` (`teacher_id`, `created_at`),
    KEY `idx_tnr_class_id` (`class_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教师班级批量通知发送记录';
