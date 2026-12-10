-- ============================================================
-- V67：统一词库导入权限显示名
--
-- 背景
--   竞赛库与证书目录导入已合并为统一入口 POST /admin/suggestions/import，
--   两者写同一张 suggestion_terms、走同一套 upsert，不存在数据边界，
--   因此不再拆分权限码，统一沿用 V66 的 competition:library:import 校验。
--   仅把该权限的显示名从「导入竞赛库」更新为「导入输入联想词库」，
--   使管理端角色权限页与新语义一致。
--
-- 边界
--   只改显示名，不改 code（改 code 会让已授予该权限的教师失效）。
--   admin 角色在 AdminAuthService 中直通，不受影响。
-- ============================================================

UPDATE `permissions`
SET `name` = '导入输入联想词库'
WHERE `code` = 'competition:library:import'
  AND `deleted_at` IS NULL;
