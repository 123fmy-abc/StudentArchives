-- ============================================================
-- V66：新增权限码「导入竞赛库」（输入联想词库管理）
--
-- 背景
--   竞赛名称不再由迁移脚本种子导入，改由管理端 21.1
--   POST /admin/suggestions/competitions/import 上传本校竞赛库文件。
--   该接口原仅校验 admin 角色（requireAdmin），教师即使被授予权限码也无法导入。
--   现改为 AdminAuthService.requireAdminOrPermission(userId, 'competition:library:import')，
--   此处补齐权限码字典并显式授予 admin 角色（admin 在 AdminAuthService 中本就直通，
--   显式授权只为权限管理界面可见、可勾选）。
--
-- 边界
--   只做「补齐」不做「回收」；教师角色默认不授予，由管理员在角色权限页按需勾选。
--   学生角色不建议授予：竞赛库为全校口径基础数据，误传会影响全校联想结果。
-- ============================================================

-- 1. 权限码（挂 data:manage 菜单下；父节点 id 按 code 反查，不写死 id）
INSERT IGNORE INTO `permissions` (`name`, `code`, `type`, `parent_id`, `sort`, `status`)
SELECT '导入竞赛库', 'competition:library:import', 3, par.`id`, 7, 1
FROM `permissions` par
WHERE par.`code` = 'data:manage'
  AND par.`deleted_at` IS NULL
  AND NOT EXISTS (
    SELECT 1 FROM `permissions` p
    WHERE p.`code` = 'competition:library:import' AND p.`deleted_at` IS NULL
  );

-- 2. 显式授予 admin 角色
INSERT IGNORE INTO `role_permissions` (`role_id`, `permission_id`)
SELECT r.`id`, p.`id`
FROM `roles` r
JOIN `permissions` p ON p.`code` = 'competition:library:import' AND p.`deleted_at` IS NULL
WHERE r.`deleted_at` IS NULL
  AND r.`status` = 1
  AND r.`code` = 'admin';
