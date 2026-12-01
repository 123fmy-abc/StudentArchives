-- ============================================================
-- V61: 自动审核（免审）配置
--
-- 背景：
--   部分申报类型（如低风险的实训项目、图书心得、职业生涯规划）无需教师逐条审核，
--   由管理员在「审批流程配置」中开启自动审核并勾选类型后，学生提交即自动通过，
--   未勾选的类型仍按原审批流生成待审核任务。
--
-- 表结构：
--   auto_audit_configs —— 每所学校一条，enabled 为总开关；
--   auto_audit_items   —— 开关开启后免审的申报类型清单（业务类型 + 业务子类型）。
--
-- 说明：
--   1. 不建 schools / users 物理外键，引用完整性由应用层保证（与既有审批流表一致）；
--   2. 唯一索引带 is_deleted_null 生成列，软删除后可重建同类型配置；
--   3. 复用既有权限码 approval:flow:manage，不新增权限。
-- ============================================================

CREATE TABLE `auto_audit_configs` (
    `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `school_id`       BIGINT UNSIGNED NOT NULL COMMENT '所属学校 schools.id',
    `enabled`         TINYINT         NOT NULL DEFAULT 0 COMMENT '自动审核总开关：0=关闭 1=开启',
    `created_by`      BIGINT UNSIGNED NOT NULL COMMENT '配置创建人 users.id（自动审核记录沿用该审批人）',
    `created_at`      TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted_at`      TIMESTAMP       NULL DEFAULT NULL COMMENT '软删除时间',
    `is_deleted_null` TINYINT(1)      GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, 0, NULL)) STORED NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_aac_school` (`school_id`, `is_deleted_null`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='自动审核总开关（每校一条）';

CREATE TABLE `auto_audit_items` (
    `id`                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `school_id`         BIGINT UNSIGNED NOT NULL COMMENT '所属学校 schools.id',
    `business_type`     VARCHAR(100)    NOT NULL COMMENT '业务类型：Archive/AwardApplication/CareerPlan',
    `business_sub_type` VARCHAR(100)    NULL DEFAULT NULL COMMENT '档案类型/奖项类型编码；CareerPlan 为 NULL',
    `created_at`        TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`        TIMESTAMP       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted_at`        TIMESTAMP       NULL DEFAULT NULL COMMENT '软删除时间',
    `is_deleted_null`   TINYINT(1)      GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, 0, NULL)) STORED NULL,
    PRIMARY KEY (`id`),
    KEY `idx_aai_school` (`school_id`),
    UNIQUE KEY `uk_aai_school_type` (`school_id`, `business_type`, `business_sub_type`, `is_deleted_null`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='自动审核免审申报类型清单';
