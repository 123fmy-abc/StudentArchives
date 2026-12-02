package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.PageParam;
import com.example.studentarchives.common.PageResult;
import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Fmy.message.response.TeacherBatchNotificationResult;
import com.example.studentarchives.dto.Fmy.message.response.TeacherNotificationClassItem;
import com.example.studentarchives.dto.Fmy.message.response.TeacherNotificationRecordItem;
import com.example.studentarchives.dto.Fmy.profile.request.ExportRequest;
import com.example.studentarchives.dto.Fmy.profile.response.CareerPlanDetailResponse;
import com.example.studentarchives.dto.Fmy.profile.response.ExportSubmitResponse;
import com.example.studentarchives.dto.Fmy.profile.response.GrowthTimelineResponse;
import com.example.studentarchives.dto.Fmy.profile.response.ProfileInfoResponse;
import com.example.studentarchives.dto.Fmy.profile.response.TeacherStudentProfileResponse;
import com.example.studentarchives.dto.Fmy.profile.response.TeacherWeaknessItemResponse;
import com.example.studentarchives.entity.message.TeacherNotificationRecord;
import com.example.studentarchives.entity.org.Clazz;
import com.example.studentarchives.entity.org.Major;
import com.example.studentarchives.entity.weakness.WeaknessAnalysis;
import com.example.studentarchives.enums.AISuggestionSourceEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.ClazzRepository;
import com.example.studentarchives.repository.MajorRepository;
import com.example.studentarchives.repository.StudentProfileRepository;
import com.example.studentarchives.repository.TeacherNotificationRecordRepository;
import com.example.studentarchives.repository.WeaknessAnalysisRepository;
import com.example.studentarchives.service.common.AdminAuthService;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 教师端学生管理服务（《教师端接口文档》十六、学生管理模块）
 * <p>
 * 三个接口均复用学生端既有服务，仅教师侧增加 {@code role_scopes} 范围校验：
 * <ul>
 *   <li>学生档案详情：复用 {@link ProfileService#getProfileInfo}（学生端 GET /profile/info 同一服务）；</li>
 *   <li>成长时间轴：复用 {@link ProfileService#getGrowthTimeline}（学生端 4.2 同一服务，viewType 默认 list）；</li>
 *   <li>职业规划详情：复用 {@link ProfileCareerPlanService#getPlanDetail}（学生端 4.6 同一服务）。</li>
 * </ul>
 * 越权（学生不在教师授权范围内）返回 20005 无访问权限。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherStudentService {

    private final AdminAuthService adminAuthService;
    private final TeacherScopeValidator scopeValidator;
    private final ProfileService profileService;
    private final ProfileCareerPlanService profileCareerPlanService;
    private final WeaknessAnalysisRepository weaknessAnalysisRepository;
    private final ResumeExportService resumeExportService;
    private final MessageProducer messageProducer;
    private final ClazzRepository clazzRepository;
    private final MajorRepository majorRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final TeacherNotificationRecordRepository notificationRecordRepository;

    /** LocalDateTime → ISO 8601 带时区格式化器 */
    private static final DateTimeFormatter ISO_WITH_ZONE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    /** 单次班级批量通知的收件人上限，避免误操作一次触达过多学生 */
    private static final int MAX_BATCH_RECIPIENTS = 300;

    /** 相同内容重复提交的拦截窗口（秒） */
    private static final long DUPLICATE_WINDOW_SECONDS = 60;

    /**
     * 重复提交拦截：teacherId|classId|title|content → 首次提交标记。
     * 窗口内命中说明是双击/刷新导致的重复发送，直接拒绝。
     */
    private final Cache<String, Boolean> recentBatchSendKeys = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(DUPLICATE_WINDOW_SECONDS))
            .maximumSize(10_000)
            .build();

    /** 正在发送中的教师，避免并发请求同时穿透防重 */
    private final Set<Long> inFlightBatchSenders = ConcurrentHashMap.newKeySet();

    /**
     * 获取学生档案详情（GET /teacher/students/{studentId}/profile）
     * <p>
     * 范围校验通过后，以目标学生 userId 调用学生端 {@link ProfileService#getProfileInfo}，
     * 组装档案主体并平铺返回，附加 {@code isInScope=true} 标记。
     *
     * @param teacherId 当前教师用户 ID
     * @param studentId 目标学生用户 ID
     * @return 学生档案详情（含 isInScope 标记）
     */
    @Transactional(readOnly = true)
    public TeacherStudentProfileResponse getStudentProfile(Long teacherId, Long studentId) {
        scopeValidator.ensureStudentInScope(teacherId, studentId, adminAuthService.getOperatorSchoolId(teacherId));
        ProfileInfoResponse profile = profileService.getProfileInfo(studentId);
        return TeacherStudentProfileResponse.builder()
                .isInScope(true)
                .profile(profile)
                .build();
    }

    /**
     * 获取学生成长时间轴（GET /teacher/students/{studentId}/growth-timeline）
     * <p>
     * 范围校验通过后，以目标学生 userId 调用学生端 {@link ProfileService#getGrowthTimeline}
     * （viewType 固定 list，与学生端默认一致）。
     *
     * @param teacherId  当前教师用户 ID
     * @param studentId  目标学生用户 ID
     * @param semesterId 学期 ID 筛选
     * @param eventType  事件类型：1=奖项 2=成绩 3=实践 4=职业规划 5=短板改进 6=能力提升
     * @param status     审核状态筛选
     * @return 成长时间轴响应
     */
    @Transactional(readOnly = true)
    public GrowthTimelineResponse getGrowthTimeline(Long teacherId, Long studentId,
                                                    Long semesterId, Integer eventType, Integer status) {
        scopeValidator.ensureStudentInScope(teacherId, studentId, adminAuthService.getOperatorSchoolId(teacherId));
        return profileService.getGrowthTimeline(studentId, semesterId, eventType, status, "list");
    }

    /**
     * 获取学生职业规划详情（GET /teacher/students/{studentId}/career-plans/{planId}）
     * <p>
     * 范围校验通过后，以目标学生 userId 调用学生端 {@link ProfileCareerPlanService#getPlanDetail}
     * （服务内自带归属校验：plan 不属于该学生返回 30001）。
     *
     * @param teacherId 当前教师用户 ID
     * @param studentId 目标学生用户 ID
     * @param planId    规划 ID
     * @return 规划详情
     */
    @Transactional(readOnly = true)
    public CareerPlanDetailResponse getCareerPlanDetail(Long teacherId, Long studentId, Long planId) {
        scopeValidator.ensureStudentInScope(teacherId, studentId, adminAuthService.getOperatorSchoolId(teacherId));
        return profileCareerPlanService.getPlanDetail(studentId, planId);
    }

    /**
     * 获取学生短板分析列表（GET /teacher/students/{studentId}/weaknesses）
     * <p>
     * 范围校验通过后，复用 {@link WeaknessAnalysisRepository#findByUserIdOrderByCreatedAtDesc}
     * 查询目标学生的短板分析（与学生端 4.1 个人档案短板分析同源），
     * 按创建时间倒序返回，并补充 {@code source} / {@code sourceLabel}。
     *
     * @param teacherId 当前教师用户 ID
     * @param studentId 目标学生用户 ID
     * @return 短板分析列表（文档 12.6.1）
     */
    @Transactional(readOnly = true)
    public List<TeacherWeaknessItemResponse> getWeaknesses(Long teacherId, Long studentId) {
        scopeValidator.ensureStudentInScope(teacherId, studentId, adminAuthService.getOperatorSchoolId(teacherId));
        return weaknessAnalysisRepository.findByUserIdOrderByCreatedAtDesc(studentId)
                .stream()
                .map(this::toWeaknessItem)
                .collect(Collectors.toList());
    }

    /**
     * 教师查看/导出学生简历（POST /teacher/students/{studentId}/resume/export）。
     * <p>
     * 先校验学生是否在教师授权范围，再复用简历导出服务；导出任务与操作日志记在教师名下，
     * 不会给该学生发送“简历导出完成”通知。
     */
    public ExportSubmitResponse exportStudentResume(Long teacherId, Long studentId, ExportRequest request) {
        scopeValidator.ensureStudentInScope(teacherId, studentId, adminAuthService.getOperatorSchoolId(teacherId));
        return resumeExportService.exportForTeacher(teacherId, studentId, request);
    }

    /**
     * 教师向单个学生发送站内私信（POST /teacher/students/{studentId}/notifications）。
     * <p>
     * 通过 MessageProducer 的 private_message 通道写入学生收件箱，senderType=2（人工），
     * 发送者记为当前教师；批量发送见 {@link #sendBatchStudentNotification}。
     */
    @Transactional
    public void sendStudentNotification(Long teacherId, Long studentId, String title, String content) {
        scopeValidator.ensureStudentInScope(teacherId, studentId, adminAuthService.getOperatorSchoolId(teacherId));
        String normalizedTitle = normalizeNotificationTitle(title);
        String normalizedContent = normalizeNotificationContent(content);
        messageProducer.privateMessage(studentId, teacherId, normalizedTitle, normalizedContent,
                "student", null, null);
    }

    /**
     * 教师可发送通知的班级列表（GET /teacher/students/notification-classes）。
     * <p>
     * 仅返回 {@code role_scopes} 授权范围内的班级，附带学生人数与所属专业，
     * 供前端在发送前预览收件规模。
     */
    @Transactional(readOnly = true)
    public List<TeacherNotificationClassItem> listNotificationClasses(Long teacherId) {
        Long schoolId = adminAuthService.getOperatorSchoolId(teacherId);
        Set<Long> classIds = scopeValidator.authorizedClassIds(teacherId, schoolId);
        if (classIds.isEmpty()) {
            return List.of();
        }
        List<Clazz> classes = clazzRepository.findByIdIn(classIds);
        if (classes.isEmpty()) {
            return List.of();
        }
        Map<Long, Integer> countByClass = new HashMap<>();
        for (Object[] row : studentProfileRepository.countNotificationRecipientsByClassIdIn(classIds)) {
            if (row[0] != null && row[1] != null) {
                countByClass.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue());
            }
        }
        List<Long> majorIds = classes.stream()
                .map(Clazz::getMajorId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> majorNameById = new HashMap<>();
        if (!majorIds.isEmpty()) {
            for (Major major : majorRepository.findByIdIn(majorIds)) {
                majorNameById.put(major.getId(), major.getName());
            }
        }
        return classes.stream()
                .filter(c -> c.getStatus() == null || c.getStatus() == 1)
                .sorted(Comparator
                        .comparing((Clazz c) -> c.getGrade() == null ? "" : c.getGrade())
                        .thenComparing(c -> c.getName() == null ? "" : c.getName()))
                .map(c -> TeacherNotificationClassItem.builder()
                        .classId(c.getId())
                        .className(c.getName())
                        .grade(c.getGrade())
                        .majorName(c.getMajorId() == null ? null : majorNameById.get(c.getMajorId()))
                        .studentCount(countByClass.getOrDefault(c.getId(), 0))
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * 教师向授权范围内的班级批量发送站内通知（POST /teacher/students/notifications/batch）。
     * <p>
     * 处理顺序：范围校验 → 参数校验 → 并发/重复提交拦截 → 解析收件人 → 逐人写私信 → 落发送记录。
     * 收件人仅包含在校且账号正常的学生（排除已毕业与停用账号）；
     * 空班级或超过 {@link #MAX_BATCH_RECIPIENTS} 人时拒绝，避免误操作大范围打扰学生。
     *
     * @return 实际发送结果（班级 + 收件人数）
     */
    @Transactional
    public TeacherBatchNotificationResult sendBatchStudentNotification(Long teacherId, Long classId,
                                                                      String title, String content) {
        Long schoolId = adminAuthService.getOperatorSchoolId(teacherId);
        Set<Long> authorizedClassIds = scopeValidator.authorizedClassIds(teacherId, schoolId);
        if (classId == null || !authorizedClassIds.contains(classId)) {
            throw new BusinessException(ResultCode.ACCESS_DENIED, "无访问权限");
        }
        Clazz clazz = clazzRepository.findById(classId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "班级不存在"));
        String normalizedTitle = normalizeNotificationTitle(title);
        String normalizedContent = normalizeNotificationContent(content);

        // 同一教师串行发送，避免并发请求同时穿透下面的重复提交校验
        if (!inFlightBatchSenders.add(teacherId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "上一次通知仍在发送中，请稍候再试");
        }
        try {
            String dedupeKey = teacherId + "|" + classId + "|" + normalizedTitle + "|" + normalizedContent;
            if (recentBatchSendKeys.asMap().putIfAbsent(dedupeKey, Boolean.TRUE) != null) {
                throw new BusinessException(ResultCode.PARAM_ERROR,
                        "相同通知刚刚已发送，请勿重复提交");
            }
            try {
                List<Long> studentIds = studentProfileRepository
                        .findNotificationRecipientIdsByClassId(classId);
                if (studentIds.isEmpty()) {
                    throw new BusinessException(ResultCode.DATA_NOT_EXIST,
                            "该班级暂无在校学生，无法发送通知");
                }
                if (studentIds.size() > MAX_BATCH_RECIPIENTS) {
                    throw new BusinessException(ResultCode.PARAM_ERROR,
                            "单次批量通知最多 " + MAX_BATCH_RECIPIENTS + " 人，请拆分班级后重试");
                }
                for (Long studentId : studentIds) {
                    messageProducer.privateMessage(studentId, teacherId, normalizedTitle, normalizedContent,
                            "student", null, null);
                }
                TeacherNotificationRecord record = new TeacherNotificationRecord();
                record.setSchoolId(schoolId);
                record.setTeacherId(teacherId);
                record.setClassId(classId);
                record.setClassName(clazz.getName());
                record.setTitle(normalizedTitle);
                record.setContent(normalizedContent);
                record.setRecipientCount(studentIds.size());
                notificationRecordRepository.save(record);
                return TeacherBatchNotificationResult.builder()
                        .classId(classId)
                        .className(clazz.getName())
                        .recipientCount(studentIds.size())
                        .build();
            } catch (RuntimeException e) {
                // 发送失败允许立即重试，不占用重复提交窗口
                recentBatchSendKeys.invalidate(dedupeKey);
                throw e;
            }
        } finally {
            inFlightBatchSenders.remove(teacherId);
        }
    }

    /**
     * 教师本人的班级批量通知发送记录（GET /teacher/students/notifications/records）。
     */
    @Transactional(readOnly = true)
    public PageResult<TeacherNotificationRecordItem> listNotificationRecords(Long teacherId, PageParam pageParam) {
        Page<TeacherNotificationRecord> page = notificationRecordRepository
                .findByTeacherIdOrderByIdDesc(teacherId,
                        PageRequest.of(pageParam.getPage() - 1, pageParam.getPerPage()));
        List<TeacherNotificationRecordItem> items = page.getContent().stream()
                .map(record -> TeacherNotificationRecordItem.builder()
                        .id(record.getId())
                        .classId(record.getClassId())
                        .className(record.getClassName())
                        .title(record.getTitle())
                        .content(record.getContent())
                        .recipientCount(record.getRecipientCount())
                        .createdAt(toIso(record.getCreatedAt()))
                        .build())
                .collect(Collectors.toList());
        return PageResult.of(items, page.getTotalElements(), pageParam);
    }

    /** 通知标题校验：去空格、非空、长度 ≤ 100 */
    private String normalizeNotificationTitle(String title) {
        String normalizedTitle = title == null ? "" : title.trim();
        if (normalizedTitle.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "通知标题不能为空");
        }
        if (normalizedTitle.length() > 100) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "通知标题不能超过 100 个字符");
        }
        return normalizedTitle;
    }

    /** 通知内容校验：去空格、非空、长度 ≤ 2000 */
    private String normalizeNotificationContent(String content) {
        String normalizedContent = content == null ? "" : content.trim();
        if (normalizedContent.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "通知内容不能为空");
        }
        if (normalizedContent.length() > 2000) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "通知内容不能超过 2000 个字符");
        }
        return normalizedContent;
    }

    /**
     * 短板分析实体 → 教师端响应项
     */
    private TeacherWeaknessItemResponse toWeaknessItem(WeaknessAnalysis weakness) {
        return TeacherWeaknessItemResponse.builder()
                .id(weakness.getId())
                .weaknessType(weakness.getWeaknessType())
                .weaknessDesc(weakness.getWeaknessDesc())
                .severityLevel(weakness.getSeverityLevel())
                .source(weakness.getSource())
                .sourceLabel(AISuggestionSourceEnum.of(weakness.getSource()).getLabel())
                .isRead(weakness.getIsRead())
                .createdAt(toIso(weakness.getCreatedAt()))
                .build();
    }

    /**
     * LocalDateTime → ISO 8601 带时区字符串
     */
    private String toIso(LocalDateTime dateTime) {
        return dateTime != null
                ? dateTime.atZone(ZoneId.systemDefault()).format(ISO_WITH_ZONE)
                : null;
    }
}
