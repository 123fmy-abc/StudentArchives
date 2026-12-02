package com.example.studentarchives.service.Lzw;

import com.example.studentarchives.common.PageParam;
import com.example.studentarchives.common.PageResult;
import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Lzw.activity.response.ActivityDetailResponse;
import com.example.studentarchives.entity.archive.Archive;
import com.example.studentarchives.entity.award.AwardApplication;
import com.example.studentarchives.entity.career.CareerPlan;
import com.example.studentarchives.entity.approval.PendingApproval;
import com.example.studentarchives.entity.log.AuditLog;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.enums.AuditActionEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.ArchiveRepository;
import com.example.studentarchives.repository.AuditLogRepository;
import com.example.studentarchives.repository.AwardApplicationRepository;
import com.example.studentarchives.repository.CareerPlanRepository;
import com.example.studentarchives.repository.PendingApprovalRepository;
import com.example.studentarchives.repository.UserRepository;
import com.example.studentarchives.service.common.AdminAuthService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 教师端「审核历史模块」Service（《教师端接口文档》五，5.1）。
 * <p>
 * 数据来源：audit_logs，按 {@code auditor_id} 过滤当前教师；标题/类型/学生信息
 * 由 auditableType + auditableId 关联 archives / award_applications / career_plans 解析。
 * 动作枚举对齐 {@link AuditActionEnum}（1通过 2退回 3撤回 4转交）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AuditHistoryService {

    private static final DateTimeFormatter ISO_WITH_ZONE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AuditLogRepository auditLogRepository;
    private final ArchiveRepository archiveRepository;
    private final AwardApplicationRepository awardApplicationRepository;
    private final CareerPlanRepository careerPlanRepository;
    private final UserRepository userRepository;
    private final PendingApprovalRepository pendingApprovalRepository;
    private final AdminAuthService adminAuthService;
    private final ObjectMapper objectMapper;

    /**
     * 获取审核记录（GET /teacher/audits/history）
     * <p>普通教师仅返回本人的审核记录；管理员（admin 角色）返回本校所有人的审核记录，
     * 便于管理端核对审批操作。跨校数据仍按学校隔离。</p>
     *
     * @param teacherId  当前登录用户 ID
     * @param type       业务类型：archive/award/career_plan（可选）
     * @param action     审核动作：1通过 2退回 3撤回 4转交（可选）
     * @param semesterId 学期 ID（可选）
     * @param startDate  开始时间 YYYY-MM-DD（可选）
     * @param endDate    结束时间 YYYY-MM-DD（可选）
     * @param keyword    搜索学生姓名/学号/标题（可选）
     */
    public PageResult<HistoryItem> listHistory(Long teacherId, String type, Integer action,
                                               Long semesterId, String startDate, String endDate,
                                               String keyword, PageParam pageParam) {
        boolean admin = isAdmin(teacherId);
        List<AuditLog> logs = admin
                ? auditLogRepository.findAllBySchoolIdOrderByIdDesc(
                        adminAuthService.getOperatorSchoolId(teacherId))
                : auditLogRepository.findByAuditorIdOrderByIdDesc(teacherId);
        if (logs.isEmpty()) {
            return PageResult.of(Collections.emptyList(), 0, pageParam);
        }

        // 批量加载申报主体记录（按类型分组）
        List<Long> archiveIds = new ArrayList<>();
        List<Long> awardIds = new ArrayList<>();
        List<Long> planIds = new ArrayList<>();
        for (AuditLog l : logs) {
            String at = l.getAuditableType();
            if ("Archive".equals(at)) {
                archiveIds.add(l.getAuditableId());
            } else if ("AwardApplication".equals(at)) {
                awardIds.add(l.getAuditableId());
            } else if ("CareerPlan".equals(at)) {
                planIds.add(l.getAuditableId());
            }
        }
        Map<Long, Archive> archiveMap = toMap(archiveRepository.findAllById(archiveIds), Archive::getId);
        Map<Long, AwardApplication> awardMap = toMap(awardApplicationRepository.findAllById(awardIds), AwardApplication::getId);
        Map<Long, CareerPlan> planMap = toMap(careerPlanRepository.findAllById(planIds), CareerPlan::getId);

        // 批量反查已通过（status=2）待办任务：撤销审核入口所需 taskId（pending_approvals.id）。
        // 倒序查询保证每个 (approvableType, approvableId) 首条即最新一条；IN 为笛卡尔积，
        // 以 (type:id) 为 key 后仅命中请求内组合，天然过滤掉笛卡尔积中的非请求对。
        Map<String, Long> approvedTaskIdByKey = new HashMap<>();
        if (!archiveIds.isEmpty() || !awardIds.isEmpty() || !planIds.isEmpty()) {
            List<String> types = new ArrayList<>();
            List<Long> approvableIds = new ArrayList<>();
            if (!archiveIds.isEmpty()) {
                types.add("Archive");
                approvableIds.addAll(archiveIds);
            }
            if (!awardIds.isEmpty()) {
                types.add("AwardApplication");
                approvableIds.addAll(awardIds);
            }
            if (!planIds.isEmpty()) {
                types.add("CareerPlan");
                approvableIds.addAll(planIds);
            }
            for (PendingApproval pa : pendingApprovalRepository
                    .findByApprovableTypeInAndApprovableIdInAndStatusOrderByIdDesc(types, approvableIds, 2)) {
                approvedTaskIdByKey.putIfAbsent(pa.getApprovableType() + ":" + pa.getApprovableId(), pa.getId());
            }
        }

        // 批量加载学生用户
        Set<Long> userIds = new HashSet<>();
        for (AuditLog l : logs) {
            BusinessInfo info = resolveBusinessInfo(l.getAuditableType(), l.getAuditableId(),
                    archiveMap, awardMap, planMap);
            if (info != null && info.userId() != null) {
                userIds.add(info.userId());
            }
        }
        Map<Long, User> userMap = userIds.isEmpty() ? Map.of()
                : userRepository.findByIdIn(new ArrayList<>(userIds)).stream()
                        .collect(Collectors.toMap(User::getId, u -> u, (a, b) -> a));

        // 批量加载审核人（管理员查看全量记录时需要展示审核人信息）
        Set<Long> auditorIds = new HashSet<>();
        for (AuditLog l : logs) {
            if (l.getAuditorId() != null) {
                auditorIds.add(l.getAuditorId());
            }
        }
        Map<Long, User> auditorMap = auditorIds.isEmpty() ? Map.of()
                : userRepository.findByIdIn(new ArrayList<>(auditorIds)).stream()
                        .collect(Collectors.toMap(User::getId, u -> u, (a, b) -> a));

        LocalDate sd = parseDate(startDate);
        LocalDate ed = parseDate(endDate);
        String kw = keyword == null ? null : keyword.trim().toLowerCase();

        List<HistoryItem> result = new ArrayList<>();
        for (AuditLog l : logs) {
            String typeCode = toTypeCode(l.getAuditableType());
            if (type != null && !type.isEmpty() && !type.equals(typeCode)) {
                continue;
            }
            if (action != null && !action.equals(l.getAction())) {
                continue;
            }
            BusinessInfo info = resolveBusinessInfo(l.getAuditableType(), l.getAuditableId(),
                    archiveMap, awardMap, planMap);
            if (semesterId != null && (info == null || !semesterId.equals(info.semesterId()))) {
                continue;
            }
            LocalDate d = l.getCreatedAt() != null ? l.getCreatedAt().toLocalDate() : null;
            if (sd != null && (d == null || d.isBefore(sd))) {
                continue;
            }
            if (ed != null && (d == null || d.isAfter(ed))) {
                continue;
            }
            String studentName = null;
            String studentNo = null;
            if (info != null && info.userId() != null) {
                User u = userMap.get(info.userId());
                if (u != null) {
                    studentName = u.getName();
                    studentNo = u.getUserNo();
                }
            }
            User auditor = auditorMap.get(l.getAuditorId());
            String auditorName = auditor != null ? auditor.getName() : null;
            String auditorNo = auditor != null ? auditor.getUserNo() : null;
            if (kw != null && !kw.isEmpty()
                    && !contains(studentName, kw) && !contains(studentNo, kw)
                    && !contains(info != null ? info.title() : null, kw)
                    && !contains(auditorName, kw) && !contains(auditorNo, kw)) {
                continue;
            }
            AuditActionEnum actionEnum = AuditActionEnum.of(l.getAction());
            // 仅「通过」记录关联撤销入口 taskId（pending_approvals.id，status=2），其余动作恒为 null
            Long taskId = null;
            if (l.getAction() != null && l.getAction() == AuditActionEnum.APPROVE.getValue()) {
                taskId = approvedTaskIdByKey.get(l.getAuditableType() + ":" + l.getAuditableId());
            }
            result.add(HistoryItem.builder()
                    .auditId(l.getId())
                    .taskId(taskId)
                    .type(typeCode)
                    .archiveType(info != null ? info.archiveType() : null)
                    .title(info != null ? info.title() : null)
                    .studentId(info != null ? info.userId() : null)
                    .approvableId(l.getAuditableId())
                    .studentName(studentName)
                    .studentNo(studentNo)
                    .auditorId(l.getAuditorId())
                    .auditorName(auditorName)
                    .auditorNo(auditorNo)
                    .action(l.getAction())
                    .actionLabel(actionEnum != null ? actionEnum.getLabel() : null)
                    .comment(l.getComment())
                    .auditedAt(format(l.getCreatedAt()))
                    .build());
        }

        int total = result.size();
        int from = pageParam.getOffset();
        int to = Math.min(from + pageParam.getPerPage(), total);
        List<HistoryItem> page = from < total ? result.subList(from, to) : Collections.emptyList();
        return PageResult.of(page, total, pageParam);
    }

    // ==================== 私有：字段解析 ====================

    /** 当前用户是否为 admin 角色（管理员可查看本校全部审核记录） */
    private boolean isAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        AdminAuthService.OperatorRole role = adminAuthService.resolveOperatorRole(userId);
        return role != null && role.isAdmin();
    }

    /** 申报主体快照（类型编码 / 标题 / 学生用户 ID / 学期 ID） */
    private record BusinessInfo(String archiveType, String title, Long userId, Long semesterId) {
    }

    private BusinessInfo resolveBusinessInfo(String approvableType, Long approvableId,
                                             Map<Long, Archive> archiveMap,
                                             Map<Long, AwardApplication> awardMap,
                                             Map<Long, CareerPlan> planMap) {
        if (approvableType == null || approvableId == null) {
            return null;
        }
        if ("Archive".equals(approvableType)) {
            Archive a = archiveMap.get(approvableId);
            if (a == null) {
                return null;
            }
            return new BusinessInfo(a.getArchiveType(), a.getTitle(), a.getUserId(), a.getSemesterId());
        }
        if ("AwardApplication".equals(approvableType)) {
            AwardApplication a = awardMap.get(approvableId);
            if (a == null) {
                return null;
            }
            return new BusinessInfo(a.getAwardType(), a.getTitle(), a.getUserId(), a.getSemesterId());
        }
        if ("CareerPlan".equals(approvableType)) {
            CareerPlan p = planMap.get(approvableId);
            if (p == null) {
                return null;
            }
            return new BusinessInfo(null, p.getTitle(), p.getUserId(), p.getSemesterId());
        }
        return null;
    }

    private String toTypeCode(String approvableType) {
        if (approvableType == null) {
            return null;
        }
        return switch (approvableType) {
            case "Archive" -> "archive";
            case "AwardApplication" -> "award";
            case "CareerPlan" -> "career_plan";
            default -> approvableType;
        };
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (Exception e) {
            log.warn("无法解析日期参数: {}", s);
            return null;
        }
    }

    private static boolean contains(String s, String k) {
        return s != null && s.toLowerCase().contains(k);
    }

    private static String format(LocalDateTime dt) {
        if (dt == null) {
            return null;
        }
        return dt.atZone(ZONE).format(ISO_WITH_ZONE);
    }

    private static <T> Map<Long, T> toMap(List<T> list, java.util.function.Function<T, Long> keyFn) {
        if (list.isEmpty()) {
            return Map.of();
        }
        return list.stream().collect(Collectors.toMap(keyFn, t -> t, (a, b) -> a));
    }

    /**
     * 获取某条审核记录对应的申报快照（GET /teacher/audits/history/{auditId}/snapshot）。
     * <p>
     * 快照在审核动作发生时写入 audit_logs.snapshot_json，按当时版本返回；
     * 历史数据没有快照时返回 {@code snapshotAvailable=false}，由前端决定回退方式。
     */
    public HistorySnapshot getSnapshot(Long teacherId, Long auditId) {
        AuditLog logEntry = auditLogRepository.findById(auditId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "审核记录不存在"));
        if (!Objects.equals(logEntry.getAuditorId(), teacherId) && !isAdmin(teacherId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权查看该审核记录");
        }

        ActivityDetailResponse detail = null;
        boolean available = false;
        if (logEntry.getSnapshotJson() != null && !logEntry.getSnapshotJson().isBlank()) {
            try {
                detail = objectMapper.readValue(logEntry.getSnapshotJson(), ActivityDetailResponse.class);
                available = true;
            } catch (Exception e) {
                log.warn("审核历史快照解析失败: auditId={}, err={}", auditId, e.getMessage());
            }
        }
        return HistorySnapshot.builder()
                .snapshotAvailable(available)
                .snapshotAt(format(logEntry.getCreatedAt()))
                .detail(detail)
                .build();
    }

    // ==================== 响应 DTO ====================

    /** 5.2 审核历史快照 */
    @Data
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class HistorySnapshot {
        /** 是否存在审核时快照；false 表示该记录产生于快照功能上线前 */
        private boolean snapshotAvailable;
        /** 审核动作发生时间（ISO 8601） */
        private String snapshotAt;
        /** 审核时的申报详情；无快照时为 null */
        private ActivityDetailResponse detail;
    }

    /** 5.1 列表项 */
    @Data
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class HistoryItem {
        private Long auditId;
        /** 撤销审核入口任务 ID（pending_approvals.id，仅「通过」记录非空） */
        private Long taskId;
        private String type;
        private String archiveType;
        private String title;
        private String studentName;
        private String studentNo;
        /** 学生用户 ID（审核记录打开申报详情用） */
        private Long studentId;
        /** 申报主键（审核记录打开申报详情用） */
        private Long approvableId;
        /** 审核人用户 ID（管理员查看全量记录时用于区分审核人） */
        private Long auditorId;
        /** 审核人姓名 */
        private String auditorName;
        /** 审核人工号 */
        private String auditorNo;
        private Integer action;
        private String actionLabel;
        private String comment;
        private String auditedAt;
    }
}