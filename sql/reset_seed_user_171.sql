-- ============================================================
-- 一次性脚本：重置用户 171 的业务数据并写入全量种子数据
--
-- 用途：
--   1. 物理删除用户 171（users.id = 171）名下所有申报与业务数据；
--   2. 为 10 类档案申报各写 1 条「已通过」种子数据；
--   3. 为 3 类奖项申报写 5 条种子数据（科研之星覆盖 项目/软著/论文 三个子类）；
--   4. 补充成绩、学期成绩汇总、评分批次、多维画像、职业规划、
--      成长时间轴、短板分析、改进建议、成果墙证书等业务数据各 1 套。
--
-- 执行方式（凭据请使用你自己的 MySQL 客户端配置，不要写进命令历史）：
--   mysql -h <host> -P <port> -u <user> -p student_archives < sql/reset_seed_user_171.sql
--   或在 MySQL 客户端中整段执行。
--
-- 注意：
--   * 脚本为「先删后插」，可重复执行；删除范围仅限 users.id = 171 的业务数据，
--     不会删除账号本身（users / student_profiles / user_roles 保留）。
--   * 所有写操作在事务内完成，末尾 COMMIT；如需先试跑，可把 COMMIT 改成 ROLLBACK。
--   * 若用户 171 不存在或没有可用学期，脚本会跳过对应种子写入，不会报错中断。
-- ============================================================

USE `student_archives`;

START TRANSACTION;

-- ============================================================
-- 0. 参数解析：用户 / 学校 / 班级 / 专业 / 当前学期
-- ============================================================
SET @uid = 171;

SET @school_id = (SELECT `school_id` FROM `users` WHERE `id` = @uid);

SET @class_id = (
    SELECT `class_id` FROM `student_profiles`
    WHERE `user_id` = @uid AND `deleted_at` IS NULL
    ORDER BY `id` DESC LIMIT 1
);

SET @major_id = (SELECT `major_id` FROM `classes` WHERE `id` = @class_id);

SET @semester_id = (
    SELECT `id` FROM `semesters`
    WHERE `school_id` = @school_id AND `is_current` = 1 AND `deleted_at` IS NULL
    ORDER BY `id` DESC LIMIT 1
);

SET @semester_id = COALESCE(@semester_id, (
    SELECT `id` FROM `semesters`
    WHERE `school_id` = @school_id AND `deleted_at` IS NULL
    ORDER BY `start_date` DESC, `id` DESC LIMIT 1
));

SELECT @uid AS `user_id`, @school_id AS `school_id`, @class_id AS `class_id`,
       @major_id AS `major_id`, @semester_id AS `semester_id`;

-- ============================================================
-- 1. 收集待删除业务主键（临时表，事务内不产生持久化）
-- ============================================================
DROP TEMPORARY TABLE IF EXISTS tmp_u171_archives;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_awards;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_plans;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_goals;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_actions;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_weaknesses;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_timelines;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_conversations;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_generations;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_calcs;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_certs;
DROP TEMPORARY TABLE IF EXISTS tmp_u171_instances;

CREATE TEMPORARY TABLE tmp_u171_archives (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_awards (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_plans (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_goals (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_actions (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_weaknesses (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_timelines (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_conversations (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_generations (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_calcs (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_certs (id BIGINT UNSIGNED PRIMARY KEY);
CREATE TEMPORARY TABLE tmp_u171_instances (id BIGINT UNSIGNED PRIMARY KEY);

INSERT IGNORE INTO tmp_u171_archives     SELECT `id` FROM `archives` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_awards       SELECT `id` FROM `award_applications` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_plans        SELECT `id` FROM `career_plans` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_goals
    SELECT g.`id` FROM `career_goals` g
    JOIN `career_plans` p ON p.`id` = g.`career_plan_id`
    WHERE p.`user_id` = @uid;
INSERT IGNORE INTO tmp_u171_actions
    SELECT a.`id` FROM `career_actions` a
    JOIN `career_goals` g ON g.`id` = a.`goal_id`
    JOIN `career_plans` p ON p.`id` = g.`career_plan_id`
    WHERE p.`user_id` = @uid;
INSERT IGNORE INTO tmp_u171_weaknesses   SELECT `id` FROM `weakness_analyses` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_timelines    SELECT `id` FROM `growth_timelines` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_conversations SELECT `id` FROM `ai_conversations` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_generations  SELECT `id` FROM `ai_generation_logs` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_calcs        SELECT `id` FROM `score_calculations` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_certs        SELECT `id` FROM `achievement_certificates` WHERE `user_id` = @uid;
INSERT IGNORE INTO tmp_u171_instances    SELECT `id` FROM `approval_instances` WHERE `applicant_id` = @uid;

-- ============================================================
-- 2. 删除业务数据（严格按外键依赖从子到父）
-- ============================================================

-- 2.1 AI 会话与生成记录
DELETE f FROM `ai_teacher_feedbacks` f
JOIN tmp_u171_generations g ON g.`id` = f.`generation_log_id`;

DELETE m FROM `ai_messages` m
JOIN tmp_u171_conversations c ON c.`id` = m.`conversation_id`;

DELETE FROM `ai_generation_logs` WHERE `user_id` = @uid;
DELETE FROM `ai_conversations` WHERE `user_id` = @uid;

-- 2.2 成长时间轴
DELETE FROM `growth_timeline_abilities`
WHERE `timeline_id` IN (SELECT `id` FROM tmp_u171_timelines);

DELETE FROM `growth_timeline_tags`
WHERE `timeline_id` IN (SELECT `id` FROM tmp_u171_timelines);

DELETE FROM `growth_timelines` WHERE `user_id` = @uid;

-- 2.3 奖项申报（科研之星子表 -> 科研之星 -> 竞赛/双创 -> 基表）
DELETE FROM `award_published_papers`
WHERE `research_star_id` IN (
    SELECT `id` FROM `award_research_stars`
    WHERE `application_id` IN (SELECT `id` FROM tmp_u171_awards)
);

DELETE FROM `award_software_copyrights`
WHERE `research_star_id` IN (
    SELECT `id` FROM `award_research_stars`
    WHERE `application_id` IN (SELECT `id` FROM tmp_u171_awards)
);

DELETE FROM `award_research_projects`
WHERE `research_star_id` IN (
    SELECT `id` FROM `award_research_stars`
    WHERE `application_id` IN (SELECT `id` FROM tmp_u171_awards)
);

DELETE FROM `award_research_stars`
WHERE `application_id` IN (SELECT `id` FROM tmp_u171_awards);

DELETE FROM `award_competition_stars`
WHERE `application_id` IN (SELECT `id` FROM tmp_u171_awards);

DELETE FROM `award_innovation_stars`
WHERE `application_id` IN (SELECT `id` FROM tmp_u171_awards);

DELETE FROM `award_summaries` WHERE `user_id` = @uid;
DELETE FROM `award_applications` WHERE `user_id` = @uid;

-- 2.4 档案申报（10 张扩展表 -> 基表）
DELETE FROM `archive_competitions`         WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_innovations`          WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_researches`           WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_scholarships`         WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_certificates`         WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_internships`          WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_organizations`        WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_training_projects`    WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_social_practices`     WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);
DELETE FROM `archive_book_reviews`         WHERE `archive_id` IN (SELECT `id` FROM tmp_u171_archives);

DELETE FROM `archives` WHERE `user_id` = @uid;

-- 2.5 职业规划（先断开 ai_suggestion 外键，再删里程碑/行动/目标/规划）
UPDATE `career_plans` SET `ai_suggestion_id` = NULL WHERE `user_id` = @uid;

-- 兜底：其他规划若引用了本次即将删除的 AI 建议，先断开外键
UPDATE `career_plans` cp
JOIN `improvement_suggestions` s ON s.`id` = cp.`ai_suggestion_id`
SET cp.`ai_suggestion_id` = NULL
WHERE s.`weakness_id` IN (SELECT `id` FROM tmp_u171_weaknesses)
   OR s.`related_goal_id` IN (SELECT `id` FROM tmp_u171_goals);

DELETE FROM `career_milestones`
WHERE `action_id` IN (SELECT `id` FROM tmp_u171_actions);

DELETE FROM `career_actions`
WHERE `id` IN (SELECT `id` FROM tmp_u171_actions);

DELETE FROM `improvement_suggestions`
WHERE `weakness_id` IN (SELECT `id` FROM tmp_u171_weaknesses)
   OR `related_goal_id` IN (SELECT `id` FROM tmp_u171_goals);

DELETE FROM `career_goals`
WHERE `id` IN (SELECT `id` FROM tmp_u171_goals);

DELETE FROM `career_plan_feedbacks`
WHERE `career_plan_id` IN (SELECT `id` FROM tmp_u171_plans);

DELETE FROM `career_reflections`
WHERE `career_plan_id` IN (SELECT `id` FROM tmp_u171_plans) OR `user_id` = @uid;

DELETE FROM `career_plans` WHERE `user_id` = @uid;

-- 2.6 短板与进度
DELETE FROM `weakness_progress`
WHERE `weakness_id` IN (SELECT `id` FROM tmp_u171_weaknesses);

DELETE FROM `weakness_analyses` WHERE `user_id` = @uid;

-- 2.7 成绩、评分与画像
DELETE FROM `score_calculation_details`
WHERE `calculation_id` IN (SELECT `id` FROM tmp_u171_calcs);

DELETE FROM `portrait_evaluation_scores` WHERE `user_id` = @uid;
DELETE FROM `score_calculations` WHERE `user_id` = @uid;
DELETE FROM `data_completeness` WHERE `user_id` = @uid;
DELETE FROM `gpa_records` WHERE `user_id` = @uid;
DELETE FROM `semester_gpa_summaries` WHERE `user_id` = @uid;

-- 2.8 成果墙证书
DELETE FROM `achievement_certificates` WHERE `user_id` = @uid;

-- 2.9 审批链路（待办 -> 节点 -> 实例）
DELETE FROM `pending_approvals` WHERE `applicant_id` = @uid;

DELETE FROM `approval_nodes`
WHERE `instance_id` IN (SELECT `id` FROM tmp_u171_instances);

DELETE FROM `approval_instances` WHERE `applicant_id` = @uid;

-- 2.10 审核记录、版本快照、表单快照
DELETE FROM `audit_logs`
WHERE (`auditable_type` IN ('Archive', 'archive')
       AND `auditable_id` IN (SELECT `id` FROM tmp_u171_archives))
   OR (`auditable_type` IN ('AwardApplication', 'award_application', 'award')
       AND `auditable_id` IN (SELECT `id` FROM tmp_u171_awards))
   OR (`auditable_type` IN ('CareerPlan', 'career_plan')
       AND `auditable_id` IN (SELECT `id` FROM tmp_u171_plans));

DELETE FROM `model_versions`
WHERE (`model_type` IN ('archive') AND `model_id` IN (SELECT `id` FROM tmp_u171_archives))
   OR (`model_type` IN ('award_application', 'award') AND `model_id` IN (SELECT `id` FROM tmp_u171_awards))
   OR (`model_type` IN ('career_plan') AND `model_id` IN (SELECT `id` FROM tmp_u171_plans));

DELETE FROM `form_submission_snapshots`
WHERE `created_by` = @uid
   OR (`category` = 'archive'      AND `business_id` IN (SELECT `id` FROM tmp_u171_archives))
   OR (`category` = 'award'        AND `business_id` IN (SELECT `id` FROM tmp_u171_awards))
   OR (`category` = 'career_plan'  AND `business_id` IN (SELECT `id` FROM tmp_u171_plans));

-- 2.11 附件元数据（业务记录删除后清理，避免孤儿文件）
DELETE FROM `file_uploads`
WHERE `user_id` = @uid
   OR (`biz_type` = 'archive'                AND `biz_id` IN (SELECT `id` FROM tmp_u171_archives))
   OR (`biz_type` = 'award'                  AND `biz_id` IN (SELECT `id` FROM tmp_u171_awards))
   OR (`biz_type` = 'career_plan'            AND `biz_id` IN (SELECT `id` FROM tmp_u171_plans))
   OR (`biz_type` = 'career_action'          AND `biz_id` IN (SELECT `id` FROM tmp_u171_actions))
   OR (`biz_type` = 'achievement_certificate' AND `biz_id` IN (SELECT `id` FROM tmp_u171_certs));

-- ============================================================
-- 3. 写入种子数据：10 类档案申报（状态=已通过）
-- ============================================================
INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'academic_competition', '【种子】全国大学生数学建模竞赛（省级一等奖）',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 120 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'innovation_entrepreneurship', '【种子】星辰科技创业实践项目',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 180 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'academic_research', '【种子】面向校园场景的学习行为分析研究',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 150 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'scholarship', '【种子】2025-2026学年校级一等奖学金',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 90 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'honor_certificate', '【种子】全国计算机等级考试二级证书',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 210 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'internship', '【种子】成都东软学院信息化中心实习',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 100 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'organization', '【种子】计算机学院学生会技术部部长',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 60 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'training_project', '【种子】企业级 Java 后端开发实训项目',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 170 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'social_practice', '【种子】暑期“三下乡”乡村振兴社会实践',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 130 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `archives`
(`school_id`, `user_id`, `archive_type`, `title`, `semester_id`, `obtained_at`,
 `duplicate_check_status`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'book_review', '【种子】《人类简史》读书心得',
       @semester_id, DATE_SUB(CURDATE(), INTERVAL 40 DAY),
       3, 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

SET @aid1  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】全国大学生数学建模竞赛（省级一等奖）' ORDER BY `id` DESC LIMIT 1);
SET @aid2  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】星辰科技创业实践项目' ORDER BY `id` DESC LIMIT 1);
SET @aid3  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】面向校园场景的学习行为分析研究' ORDER BY `id` DESC LIMIT 1);
SET @aid4  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】2025-2026学年校级一等奖学金' ORDER BY `id` DESC LIMIT 1);
SET @aid5  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】全国计算机等级考试二级证书' ORDER BY `id` DESC LIMIT 1);
SET @aid6  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】成都东软学院信息化中心实习' ORDER BY `id` DESC LIMIT 1);
SET @aid7  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】计算机学院学生会技术部部长' ORDER BY `id` DESC LIMIT 1);
SET @aid8  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】企业级 Java 后端开发实训项目' ORDER BY `id` DESC LIMIT 1);
SET @aid9  = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】暑期“三下乡”乡村振兴社会实践' ORDER BY `id` DESC LIMIT 1);
SET @aid10 = (SELECT `id` FROM `archives` WHERE `user_id` = @uid AND `title` = '【种子】《人类简史》读书心得' ORDER BY `id` DESC LIMIT 1);

-- 3.1 学科竞赛扩展
INSERT INTO `archive_competitions`
(`archive_id`, `competition_name`, `competition_type`, `award_level`, `participant_role`, `certificate_no`)
SELECT @aid1, '全国大学生数学建模竞赛', 'academic', 'first', 'leader', 'SEED-MCM-2026-0171'
FROM DUAL WHERE @aid1 IS NOT NULL;

-- 3.2 创新创业扩展
INSERT INTO `archive_innovations`
(`archive_id`, `company_name`, `industry_type`, `project_type`, `participant_role`, `registered_at`)
SELECT @aid2, '成都星辰科技有限公司', 'internet', 'limited_liability', 'leader',
       DATE_SUB(CURDATE(), INTERVAL 240 DAY)
FROM DUAL WHERE @aid2 IS NOT NULL;

-- 3.3 学术研究扩展
INSERT INTO `archive_researches`
(`archive_id`, `project_name`, `project_level`, `project_type`, `participant_role`, `start_date`, `end_date`)
SELECT @aid3, '面向校园场景的学习行为分析研究', 'provincial', 'applied', 'leader',
       DATE_SUB(CURDATE(), INTERVAL 420 DAY), DATE_SUB(CURDATE(), INTERVAL 150 DAY)
FROM DUAL WHERE @aid3 IS NOT NULL;

-- 3.4 奖学金扩展
INSERT INTO `archive_scholarships`
(`archive_id`, `scholarship_name`, `scholarship_category`, `award_level`)
SELECT @aid4, '校级一等奖学金', 'school', 'first'
FROM DUAL WHERE @aid4 IS NOT NULL;

-- 3.5 荣誉证书扩展
INSERT INTO `archive_certificates`
(`archive_id`, `certificate_type`, `certificate_name`, `certificate_no`, `issuing_unit`, `valid_until`)
SELECT @aid5, 'computer', '全国计算机等级考试二级证书', 'NCRE-2026-000171',
       '教育部教育考试院', DATE_ADD(CURDATE(), INTERVAL 5 YEAR)
FROM DUAL WHERE @aid5 IS NOT NULL;

-- 3.6 实习经历扩展
INSERT INTO `archive_internships`
(`archive_id`, `company_name`, `location`, `position`, `start_date`, `end_date`)
SELECT @aid6, '成都东软学院信息化中心', '四川省成都市', '开发实习生',
       DATE_SUB(CURDATE(), INTERVAL 160 DAY), DATE_SUB(CURDATE(), INTERVAL 100 DAY)
FROM DUAL WHERE @aid6 IS NOT NULL;

-- 3.7 组织履历扩展
INSERT INTO `archive_organizations`
(`archive_id`, `org_level`, `department`, `position_title`, `start_date`, `end_date`)
SELECT @aid7, 'college', '计算机学院学生会', '技术部部长',
       DATE_SUB(CURDATE(), INTERVAL 330 DAY), DATE_SUB(CURDATE(), INTERVAL 60 DAY)
FROM DUAL WHERE @aid7 IS NOT NULL;

-- 3.8 实训项目扩展
INSERT INTO `archive_training_projects`
(`archive_id`, `project_name`, `project_content`, `start_date`, `end_date`)
SELECT @aid8, '企业级 Java 后端开发实训项目',
       '基于 Spring Boot 与 MySQL 完成教务模块接口开发、单元测试与部署上线。',
       DATE_SUB(CURDATE(), INTERVAL 260 DAY), DATE_SUB(CURDATE(), INTERVAL 170 DAY)
FROM DUAL WHERE @aid8 IS NOT NULL;

-- 3.9 社会实践扩展
INSERT INTO `archive_social_practices`
(`archive_id`, `activity_name`, `practice_location`, `practice_unit`, `participant_role`,
 `start_date`, `end_date`, `volunteer_hours`)
SELECT @aid9, '暑期“三下乡”乡村振兴社会实践', '四川省绵阳市游仙区',
       '共青团成都东软学院委员会', 'leader',
       DATE_SUB(CURDATE(), INTERVAL 160 DAY), DATE_SUB(CURDATE(), INTERVAL 130 DAY), 48.00
FROM DUAL WHERE @aid9 IS NOT NULL;

-- 3.10 图书心得扩展
INSERT INTO `archive_book_reviews`
(`archive_id`, `book_name`, `read_month`, `review_content`)
SELECT @aid10, '《人类简史》', DATE_SUB(CURDATE(), INTERVAL 40 DAY),
       '从认知革命、农业革命到科学革命，重新理解人类社会的形成与个体选择的意义。'
FROM DUAL WHERE @aid10 IS NOT NULL;

-- ============================================================
-- 4. 写入种子数据：奖项申报（3 类，科研之星覆盖 3 个子类）
-- ============================================================
INSERT INTO `award_applications`
(`school_id`, `user_id`, `award_type`, `title`, `semester_id`, `certificate_no`, `issuing_unit`,
 `valid_until`, `participant_role`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'competition_star', '【种子】竞赛之星：全国大学生数学建模竞赛',
       @semester_id, 'SEED-MCM-2026-0171', '中国工业与应用数学学会',
       DATE_ADD(CURDATE(), INTERVAL 3 YEAR), 'leader', 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `award_applications`
(`school_id`, `user_id`, `award_type`, `title`, `semester_id`, `certificate_no`, `issuing_unit`,
 `valid_until`, `participant_role`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'research_star', '【种子】科研之星：学习行为分析研究',
       @semester_id, NULL, '成都东软学院科研处', NULL, 'leader', 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `award_applications`
(`school_id`, `user_id`, `award_type`, `title`, `semester_id`, `certificate_no`, `issuing_unit`,
 `valid_until`, `participant_role`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'research_star', '【种子】科研之星：校园学习行为分析系统软件著作权',
       @semester_id, 'SEED-CPR-2026-0171', '中华人民共和国国家版权局', NULL, 'solo', 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `award_applications`
(`school_id`, `user_id`, `award_type`, `title`, `semester_id`, `certificate_no`, `issuing_unit`,
 `valid_until`, `participant_role`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'research_star', '【种子】科研之星：学习行为分析相关论文',
       @semester_id, NULL, '《计算机教育》编辑部', NULL, '第一作者', 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `award_applications`
(`school_id`, `user_id`, `award_type`, `title`, `semester_id`, `certificate_no`, `issuing_unit`,
 `valid_until`, `participant_role`, `status`, `submitted_at`, `audited_at`, `passed_at`,
 `current_version`, `submit_count`)
SELECT @school_id, @uid, 'innovation_star', '【种子】双创之星：星辰科技创业实践',
       @semester_id, NULL, '成都东软学院创新创业学院', NULL, 'leader', 2, NOW(), NOW(), NOW(), 1, 1
FROM DUAL WHERE @school_id IS NOT NULL;

SET @wid1 = (SELECT `id` FROM `award_applications` WHERE `user_id` = @uid AND `title` = '【种子】竞赛之星：全国大学生数学建模竞赛' ORDER BY `id` DESC LIMIT 1);
SET @wid2 = (SELECT `id` FROM `award_applications` WHERE `user_id` = @uid AND `title` = '【种子】科研之星：学习行为分析研究' ORDER BY `id` DESC LIMIT 1);
SET @wid3 = (SELECT `id` FROM `award_applications` WHERE `user_id` = @uid AND `title` = '【种子】科研之星：校园学习行为分析系统软件著作权' ORDER BY `id` DESC LIMIT 1);
SET @wid4 = (SELECT `id` FROM `award_applications` WHERE `user_id` = @uid AND `title` = '【种子】科研之星：学习行为分析相关论文' ORDER BY `id` DESC LIMIT 1);
SET @wid5 = (SELECT `id` FROM `award_applications` WHERE `user_id` = @uid AND `title` = '【种子】双创之星：星辰科技创业实践' ORDER BY `id` DESC LIMIT 1);

-- 4.1 竞赛之星明细
INSERT INTO `award_competition_stars`
(`application_id`, `competition_name`, `participated_at`, `competition_level`, `award_level`)
SELECT @wid1, '全国大学生数学建模竞赛', DATE_SUB(CURDATE(), INTERVAL 120 DAY), 'provincial', 'first'
FROM DUAL WHERE @wid1 IS NOT NULL;

-- 4.2 科研之星：科研项目
INSERT INTO `award_research_stars` (`application_id`, `primary_category`)
SELECT @wid2, 'project' FROM DUAL WHERE @wid2 IS NOT NULL;

SET @ars2 = (SELECT `id` FROM `award_research_stars` WHERE `application_id` = @wid2 ORDER BY `id` DESC LIMIT 1);

INSERT INTO `award_research_projects`
(`research_star_id`, `project_name`, `project_level`, `rank_total`, `established_at`)
SELECT @ars2, '面向校园场景的学习行为分析研究', 'provincial', '1/5', DATE_SUB(CURDATE(), INTERVAL 420 DAY)
FROM DUAL WHERE @ars2 IS NOT NULL;

-- 4.3 科研之星：软件著作权
INSERT INTO `award_research_stars` (`application_id`, `primary_category`)
SELECT @wid3, 'software_copyright' FROM DUAL WHERE @wid3 IS NOT NULL;

SET @ars3 = (SELECT `id` FROM `award_research_stars` WHERE `application_id` = @wid3 ORDER BY `id` DESC LIMIT 1);

INSERT INTO `award_software_copyrights`
(`research_star_id`, `software_name`, `rank_total`, `approved_at`)
SELECT @ars3, '校园学习行为分析系统 V1.0', '1/3', DATE_SUB(CURDATE(), INTERVAL 200 DAY)
FROM DUAL WHERE @ars3 IS NOT NULL;

-- 4.4 科研之星：发表论文
INSERT INTO `award_research_stars` (`application_id`, `primary_category`)
SELECT @wid4, 'published_paper' FROM DUAL WHERE @wid4 IS NOT NULL;

SET @ars4 = (SELECT `id` FROM `award_research_stars` WHERE `application_id` = @wid4 ORDER BY `id` DESC LIMIT 1);

INSERT INTO `award_published_papers`
(`research_star_id`, `journal_name`, `paper_title`, `rank_total`, `published_at`)
SELECT @ars4, '《计算机教育》', '基于学习行为数据的校园学业预警方法研究', '1/2',
       DATE_SUB(CURDATE(), INTERVAL 160 DAY)
FROM DUAL WHERE @ars4 IS NOT NULL;

-- 4.5 双创之星明细
INSERT INTO `award_innovation_stars`
(`application_id`, `company_name`, `industry_type`, `applicant_rank`, `registered_at`)
SELECT @wid5, '成都星辰科技有限公司', '软件和信息技术服务业', '1/3',
       DATE_SUB(CURDATE(), INTERVAL 240 DAY)
FROM DUAL WHERE @wid5 IS NOT NULL;

-- 4.6 奖项汇总（供奖项总览统计）
INSERT INTO `award_summaries`
(`user_id`, `category`, `total_count`, `max_level`, `latest_at`)
SELECT @uid, 'competition_star', 1, 'provincial', DATE_SUB(CURDATE(), INTERVAL 120 DAY)
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `award_summaries`
(`user_id`, `category`, `total_count`, `max_level`, `latest_at`)
SELECT @uid, 'research_star', 3, 'provincial', DATE_SUB(CURDATE(), INTERVAL 160 DAY)
FROM DUAL WHERE @school_id IS NOT NULL;

INSERT INTO `award_summaries`
(`user_id`, `category`, `total_count`, `max_level`, `latest_at`)
SELECT @uid, 'innovation_star', 1, 'school', DATE_SUB(CURDATE(), INTERVAL 180 DAY)
FROM DUAL WHERE @school_id IS NOT NULL;

-- ============================================================
-- 5. 写入种子数据：成绩明细 + 学期成绩汇总
-- ============================================================
INSERT INTO `gpa_records`
(`school_id`, `user_id`, `semester_id`, `course_code`, `course_name`, `course_type`,
 `attempt_no`, `score`, `gpa`, `credit`)
SELECT @school_id, @uid, @semester_id, 'SEED-CS101', '程序设计基础', '必修', 1, 92.00, 4.20, 3.0
FROM DUAL WHERE @school_id IS NOT NULL AND @semester_id IS NOT NULL;

INSERT INTO `gpa_records`
(`school_id`, `user_id`, `semester_id`, `course_code`, `course_name`, `course_type`,
 `attempt_no`, `score`, `gpa`, `credit`)
SELECT @school_id, @uid, @semester_id, 'SEED-CS102', '数据结构与算法', '必修', 1, 88.00, 3.80, 3.0
FROM DUAL WHERE @school_id IS NOT NULL AND @semester_id IS NOT NULL;

INSERT INTO `gpa_records`
(`school_id`, `user_id`, `semester_id`, `course_code`, `course_name`, `course_type`,
 `attempt_no`, `score`, `gpa`, `credit`)
SELECT @school_id, @uid, @semester_id, 'SEED-CS103', '数据库原理', '必修', 1, 90.00, 4.00, 3.0
FROM DUAL WHERE @school_id IS NOT NULL AND @semester_id IS NOT NULL;

INSERT INTO `gpa_records`
(`school_id`, `user_id`, `semester_id`, `course_code`, `course_name`, `course_type`,
 `attempt_no`, `score`, `gpa`, `credit`)
SELECT @school_id, @uid, @semester_id, 'SEED-CS104', 'Web 应用开发', '选修', 1, 94.00, 4.40, 2.0
FROM DUAL WHERE @school_id IS NOT NULL AND @semester_id IS NOT NULL;

INSERT INTO `gpa_records`
(`school_id`, `user_id`, `semester_id`, `course_code`, `course_name`, `course_type`,
 `attempt_no`, `score`, `gpa`, `credit`)
SELECT @school_id, @uid, @semester_id, 'SEED-EN101', '大学英语（四）', '必修', 1, 85.00, 3.50, 3.0
FROM DUAL WHERE @school_id IS NOT NULL AND @semester_id IS NOT NULL;

INSERT INTO `semester_gpa_summaries`
(`user_id`, `semester_id`, `class_id`, `major_id`, `course_count`, `total_credit`,
 `weighted_gpa`, `average_score`, `rank_in_class`, `rank_in_major`)
SELECT @uid, @semester_id, @class_id, @major_id, 5, 14.00, 3.96, 89.80, 3, 8
FROM DUAL WHERE @uid IS NOT NULL AND @semester_id IS NOT NULL;

-- ============================================================
-- 6. 写入种子数据：评分批次 + 多维画像
--    （画像页读取 portrait_evaluation_scores，不依赖指标配置是否存在）
-- ============================================================
INSERT IGNORE INTO `ability_dimensions`
(`dimension_code`, `dimension_name`, `description`, `sort`, `status`) VALUES
('academic',    '学业成绩', '课程成绩与绩点水平',     1, 1),
('competition', '竞赛实践', '学科竞赛与职业技能证书', 2, 1),
('practice',    '社会实践', '志愿服务与公益实践',     3, 1),
('quality',     '综合素质', '技能证书与学生干部任职', 4, 1),
('moral',       '德育素养', '纪律与德育表现',         5, 1);

INSERT INTO `score_calculations`
(`user_id`, `semester_id`, `calculated_at`, `rule_version`, `data_source`, `trigger_type`, `operator_id`, `status`)
SELECT @uid, @semester_id, NOW(), 1, '种子数据-用户171', 2, NULL, 1
FROM DUAL WHERE @uid IS NOT NULL AND @semester_id IS NOT NULL;

SET @calc_id = (
    SELECT `id` FROM `score_calculations`
    WHERE `user_id` = @uid AND `data_source` = '种子数据-用户171'
    ORDER BY `id` DESC LIMIT 1
);

-- 6.1 若该校已配置三级指标，则同步写入评分明细，保持批次与明细一致
SET @leaf_version = (
    SELECT `version` FROM `evaluation_indicators`
    WHERE `school_id` = @school_id AND `level` = 3 AND `status` = 1 AND `deleted_at` IS NULL
    ORDER BY `version` DESC, `id` DESC LIMIT 1
);

INSERT INTO `score_calculation_details`
(`calculation_id`, `indicator_id`, `dimension_code`, `raw_score`, `weight`, `weighted_score`, `source_archive_ids`)
SELECT @calc_id, leaf.`id`,
       COALESCE(leaf.`dimension_code`, l2.`dimension_code`, l1.`dimension_code`),
       85.00, leaf.`weight`, ROUND(85.00 * leaf.`weight`, 2), JSON_ARRAY()
FROM `evaluation_indicators` leaf
LEFT JOIN `evaluation_indicators` l2 ON l2.`id` = leaf.`parent_id`
LEFT JOIN `evaluation_indicators` l1 ON l1.`id` = l2.`parent_id`
WHERE @calc_id IS NOT NULL
  AND @leaf_version IS NOT NULL
  AND leaf.`level` = 3 AND leaf.`status` = 1 AND leaf.`deleted_at` IS NULL
  AND leaf.`version` = @leaf_version
  AND COALESCE(leaf.`dimension_code`, l2.`dimension_code`, l1.`dimension_code`) IS NOT NULL;

-- 6.2 五维画像得分
INSERT INTO `portrait_evaluation_scores`
(`user_id`, `semester_id`, `calculation_id`, `dimension_code`, `score`, `target_score`,
 `change`, `gap`, `compared_semester_id`, `rule_version`, `evaluated_at`)
SELECT @uid, @semester_id, @calc_id, s.`code`, s.`score`, 100.00, 2.00,
       ROUND(100.00 - s.`score`, 2), NULL, 1, NOW()
FROM (
    SELECT 'academic' AS `code`, 88.00 AS `score`
    UNION ALL SELECT 'competition', 84.00
    UNION ALL SELECT 'practice',    82.00
    UNION ALL SELECT 'quality',     90.00
    UNION ALL SELECT 'moral',       86.00
) s
JOIN `ability_dimensions` d ON d.`dimension_code` = s.`code` AND d.`deleted_at` IS NULL
WHERE @uid IS NOT NULL AND @semester_id IS NOT NULL AND @calc_id IS NOT NULL;

-- ============================================================
-- 7. 写入种子数据：职业规划（规划 + 目标 + 行动 + 里程碑 + 反思）
-- ============================================================
INSERT INTO `career_plans`
(`school_id`, `user_id`, `current_version`, `submit_count`, `semester_id`, `title`, `content`,
 `requirement`, `source`, `require_confirm`, `progress_rate`, `status`,
 `submitted_at`, `audited_at`, `passed_at`)
SELECT @school_id, @uid, 1, 1, @semester_id, '【种子】Java 后端开发工程师成长规划',
       '围绕 Java 后端开发方向，完成核心课程学习、项目实战与实习积累，形成可展示的作品集。',
       '每学期至少完成 1 个完整项目，并输出复盘文档。',
       1, 1, 30, 2, NOW(), NOW(), NOW()
FROM DUAL WHERE @school_id IS NOT NULL;

SET @plan_id = (
    SELECT `id` FROM `career_plans`
    WHERE `user_id` = @uid AND `title` = '【种子】Java 后端开发工程师成长规划'
    ORDER BY `id` DESC LIMIT 1
);

INSERT INTO `career_goals`
(`career_plan_id`, `goal_title`, `goal_desc`, `target_date`, `source`, `status`, `sort`)
SELECT @plan_id, '夯实 Java 后端基础', '掌握 Spring Boot、MySQL、Redis 等核心技术栈。',
       DATE_ADD(CURDATE(), INTERVAL 6 MONTH), 1, 1, 1
FROM DUAL WHERE @plan_id IS NOT NULL;

SET @goal_id = (
    SELECT `id` FROM `career_goals`
    WHERE `career_plan_id` = @plan_id AND `goal_title` = '夯实 Java 后端基础'
    ORDER BY `id` DESC LIMIT 1
);

INSERT INTO `career_actions`
(`goal_id`, `action_title`, `action_desc`, `status`, `source`, `start_date`, `end_date`,
 `completion_rate`, `sort`)
SELECT @goal_id, '完成 Spring Boot 实战项目', '独立完成一个带权限与审批流的后端项目。',
       1, 1, DATE_SUB(CURDATE(), INTERVAL 30 DAY), DATE_ADD(CURDATE(), INTERVAL 90 DAY), 40, 1
FROM DUAL WHERE @goal_id IS NOT NULL;

SET @action_id = (
    SELECT `id` FROM `career_actions`
    WHERE `goal_id` = @goal_id AND `action_title` = '完成 Spring Boot 实战项目'
    ORDER BY `id` DESC LIMIT 1
);

INSERT INTO `career_milestones`
(`action_id`, `milestone_title`, `milestone_date`, `is_achieved`, `sort`)
SELECT @action_id, '完成核心接口开发并通过联调', DATE_ADD(CURDATE(), INTERVAL 45 DAY), 0, 1
FROM DUAL WHERE @action_id IS NOT NULL;

INSERT INTO `career_reflections`
(`career_plan_id`, `user_id`, `semester_id`, `reflection_content`)
SELECT @plan_id, @uid, @semester_id,
       '本阶段完成了基础语法与框架入门，下一阶段需要加强数据库设计与接口文档能力。'
FROM DUAL WHERE @plan_id IS NOT NULL;

-- ============================================================
-- 8. 写入种子数据：成长时间轴（关联档案 1 + 标签 + 能力维度得分）
-- ============================================================
INSERT INTO `growth_timelines`
(`school_id`, `user_id`, `semester_id`, `event_type`, `event_name`, `content`, `cover_image`,
 `event_at`, `source_id`, `source_type`, `event_key`, `status`)
SELECT @school_id, @uid, @semester_id, 1,
       '【种子】全国大学生数学建模竞赛（省级一等奖）',
       '作为负责人带队参赛，完成建模、求解与论文写作，最终获得省级一等奖。',
       NULL, DATE_SUB(CURDATE(), INTERVAL 120 DAY), @aid1, 'archive',
       'seed-u171-archive-competition', 2
FROM DUAL WHERE @school_id IS NOT NULL AND @aid1 IS NOT NULL;

SET @timeline_id = (
    SELECT `id` FROM `growth_timelines`
    WHERE `user_id` = @uid AND `event_key` = 'seed-u171-archive-competition'
    ORDER BY `id` DESC LIMIT 1
);

INSERT INTO `growth_timeline_tags` (`timeline_id`, `tag_name`)
SELECT @timeline_id, '学科竞赛' FROM DUAL WHERE @timeline_id IS NOT NULL
UNION ALL
SELECT @timeline_id, '省级' FROM DUAL WHERE @timeline_id IS NOT NULL
UNION ALL
SELECT @timeline_id, '数学建模' FROM DUAL WHERE @timeline_id IS NOT NULL;

INSERT INTO `growth_timeline_abilities` (`timeline_id`, `dimension_code`, `score`)
SELECT @timeline_id, 'competition', 10.00
FROM DUAL
WHERE @timeline_id IS NOT NULL
  AND EXISTS (SELECT 1 FROM `ability_dimensions` WHERE `dimension_code` = 'competition' AND `deleted_at` IS NULL);

-- ============================================================
-- 9. 写入种子数据：短板分析 + 改进建议 + 改进进度
-- ============================================================
INSERT INTO `weakness_analyses`
(`user_id`, `weakness_type`, `weakness_desc`, `source`, `teacher_id`, `severity_level`,
 `target_score`, `is_read`, `related_type`, `related_id`)
SELECT @uid, '科研能力', '论文写作与科研成果产出偏少，需要加强文献阅读与实证研究训练。',
       1, NULL, 3, 80, 0, 'indicator', NULL
FROM DUAL WHERE @school_id IS NOT NULL;

SET @weak_id = (
    SELECT `id` FROM `weakness_analyses`
    WHERE `user_id` = @uid AND `weakness_type` = '科研能力'
    ORDER BY `id` DESC LIMIT 1
);

INSERT INTO `improvement_suggestions`
(`weakness_id`, `suggestion_type`, `related_goal_id`, `suggestion_content`, `source`,
 `teacher_id`, `is_implemented`)
SELECT @weak_id, '科研训练', @goal_id,
       '每两周精读 1 篇核心期刊论文并输出摘要，学期内完成 1 篇课程论文投稿。',
       1, NULL, 0
FROM DUAL WHERE @weak_id IS NOT NULL;

INSERT INTO `weakness_progress`
(`weakness_id`, `progress_value`, `progress_desc`, `recorded_at`)
SELECT @weak_id, 30, '已建立文献阅读清单，并完成 3 篇论文精读。', NOW()
FROM DUAL WHERE @weak_id IS NOT NULL;

-- ============================================================
-- 10. 写入种子数据：成果墙证书
-- ============================================================
INSERT INTO `achievement_certificates`
(`school_id`, `user_id`, `title`, `category`, `event_at`, `semester_id`, `issuer`,
 `certificate_no`, `award_level`, `participant_role`)
SELECT @school_id, @uid, '全国计算机等级考试二级证书', 'honor',
       DATE_SUB(CURDATE(), INTERVAL 210 DAY), @semester_id, '教育部教育考试院',
       'NCRE-2026-000171', NULL, 'solo'
FROM DUAL WHERE @school_id IS NOT NULL;

COMMIT;

-- ============================================================
-- 11. 执行结果核对
-- ============================================================
SELECT '档案申报' AS `数据类别`, COUNT(*) AS `条数` FROM `archives`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '奖项申报', COUNT(*) FROM `award_applications`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '成绩明细', COUNT(*) FROM `gpa_records`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '学期成绩汇总', COUNT(*) FROM `semester_gpa_summaries`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '画像维度', COUNT(*) FROM `portrait_evaluation_scores`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '职业规划', COUNT(*) FROM `career_plans`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '成长时间轴', COUNT(*) FROM `growth_timelines`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '短板分析', COUNT(*) FROM `weakness_analyses`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
UNION ALL
SELECT '成果证书', COUNT(*) FROM `achievement_certificates`
WHERE `user_id` = @uid AND `deleted_at` IS NULL;

SELECT `archive_type`, `title`, `status` FROM `archives`
WHERE `user_id` = @uid AND `deleted_at` IS NULL
ORDER BY `id`;
