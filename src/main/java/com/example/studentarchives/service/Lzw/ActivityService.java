package com.example.studentarchives.service.Lzw;

import com.example.studentarchives.common.PageParam;
import com.example.studentarchives.common.PageResult;
import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.config.Fmy.OssProperties;
import com.example.studentarchives.dto.Lzw.activity.request.ActivityListRequest;
import com.example.studentarchives.dto.Lzw.activity.response.ActivityDetailResponse;
import com.example.studentarchives.dto.Lzw.activity.response.ActivityListItemResponse;
import com.example.studentarchives.dto.Lzw.activity.response.ActivityStatusResponse;
import com.example.studentarchives.entity.archive.*;
import com.example.studentarchives.entity.approval.ApprovalInstance;
import com.example.studentarchives.entity.approval.ApprovalNode;
import com.example.studentarchives.entity.approval.PendingApproval;
import com.example.studentarchives.entity.award.AwardApplication;
import com.example.studentarchives.entity.career.CareerAction;
import com.example.studentarchives.entity.career.CareerGoal;
import com.example.studentarchives.entity.career.CareerMilestone;
import com.example.studentarchives.entity.career.CareerPlan;
import com.example.studentarchives.entity.career.CareerReflection;
import com.example.studentarchives.entity.embed.ArchiveAuditInfo;
import com.example.studentarchives.entity.file.AttachmentRelation;
import com.example.studentarchives.entity.foundation.Dictionary;
import com.example.studentarchives.entity.org.Semester;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.entity.version.ModelVersion;
import com.example.studentarchives.enums.ActivityTypeEnum;
import com.example.studentarchives.enums.ApplyStatusEnum;
import com.example.studentarchives.enums.ApprovalInstanceStatusEnum;
import com.example.studentarchives.enums.ApprovalNodeActionEnum;
import com.example.studentarchives.enums.ArchiveTypeEnum;
import com.example.studentarchives.enums.AttachmentBizTypeEnum;
import com.example.studentarchives.enums.AwardTypeEnum;
import com.example.studentarchives.enums.CareerProgressStatusEnum;
import com.example.studentarchives.enums.FileStatusEnum;
import com.example.studentarchives.enums.ModelVersionModelTypeEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.*;
import com.example.studentarchives.support.SemesterEventTimeValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 动态记录 Service
 * <p>
 * 聚合 archives / award_applications / career_plans 三张表的数据，
 * 提供统一的列表、详情、编辑、删除、撤回功能。
 * <p>
 * 所有操作均校验 userId 归属权，禁止越权访问他人记录。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ActivityService {

    private final ArchiveRepository archiveRepository;
    private final AwardApplicationRepository awardApplicationRepository;
    private final CareerPlanRepository careerPlanRepository;
    private final CareerGoalRepository careerGoalRepository;
    private final CareerActionRepository careerActionRepository;
    private final CareerMilestoneRepository careerMilestoneRepository;
    private final CareerReflectionRepository careerReflectionRepository;
    private final AttachmentRelationRepository attachmentRelationRepository;
    private final SemesterRepository semesterRepository;
    private final SemesterEventTimeValidator semesterEventTimeValidator;
    private final ModelVersionRepository modelVersionRepository;
    private final UserRepository userRepository;
    private final DictionaryRepository dictionaryRepository;
    private final ApprovalSubmitService approvalSubmitService;
    private final PendingApprovalRepository pendingApprovalRepository;
    private final ApprovalInstanceRepository approvalInstanceRepository;
    private final ApprovalNodeRepository approvalNodeRepository;

    // Archive extension repositories
    private final ArchiveCompetitionRepository competitionRepository;
    private final ArchiveScholarshipRepository scholarshipRepository;
    private final ArchiveInnovationRepository innovationRepository;
    private final ArchiveResearchRepository researchRepository;
    private final ArchiveCertificateRepository certificateRepository;
    private final ArchiveInternshipRepository internshipRepository;
    private final ArchiveOrganizationRepository organizationRepository;
    private final ArchiveTrainingProjectRepository trainingProjectRepository;
    private final ArchiveSocialPracticeRepository socialPracticeRepository;
    private final ArchiveBookReviewRepository bookReviewRepository;

    // Award extension repositories
    private final AwardCompetitionStarRepository competitionStarRepository;
    private final AwardInnovationStarRepository innovationStarRepository;
    private final AwardResearchStarRepository researchStarRepository;
    private final AwardResearchProjectRepository researchProjectRepository;
    private final AwardSoftwareCopyrightRepository softwareCopyrightRepository;
    private final AwardPublishedPaperRepository publishedPaperRepository;
    private final OssProperties ossProperties;
    private final ApplicationService applicationService;
    private final AwardService awardService;
    private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    /** 允许的排序字段白名单 */
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("submit_time", "created_at", "updated_at", "id");

    // ==================== 列表 ====================

    /**
     * 获取动态记录列表（跨 3 表聚合 + 内存筛选排序分页）
     *
     * @param request 筛选 + 分页参数
     * @param userId  当前登录用户 ID
     * @return 分页结果
     */
    public PageResult<ActivityListItemResponse> list(ActivityListRequest request, Long userId) {
        List<ActivityListItemResponse> allItems = new ArrayList<>();

        String filterType = request.getType();
        boolean fetchAll = (filterType == null || filterType.isEmpty());

        // 1. 查询各源表（先统一转为列表项 DTO，再统一筛选，
        //    保证 keyword 能同时匹配标题与前端实际展示的动态内容 content）
        if (fetchAll || "archive".equals(filterType)) {
            for (Archive a : archiveRepository.findByUserId(userId)) {
                allItems.add(toListItem(a));
            }
        }

        if (fetchAll || "award".equals(filterType)) {
            for (AwardApplication a : awardApplicationRepository.findByUserId(userId)) {
                allItems.add(toListItem(a));
            }
        }

        if (fetchAll || "career_plan".equals(filterType)) {
            for (CareerPlan p : careerPlanRepository.findByUserId(userId)) {
                allItems.add(toListItem(p));
            }
        }

        // 2. 筛选
        List<ActivityListItemResponse> filtered = allItems.stream()
                .filter(item -> matchesFilter(item, request))
                .collect(Collectors.toList());

        // 3. 排序：按 submitTime 倒序（nulls last），再按 id 倒序
        filtered.sort(Comparator
                .comparing(ActivityListItemResponse::getSubmitTime,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ActivityListItemResponse::getId, Comparator.reverseOrder()));

        // 4. 分页
        int total = filtered.size();
        int fromIndex = request.getOffset();
        int toIndex = Math.min(fromIndex + request.getPerPage(), total);

        List<ActivityListItemResponse> page = (fromIndex < total)
                ? filtered.subList(fromIndex, toIndex)
                : Collections.emptyList();

        return PageResult.of(page, total, request);
    }

    // ==================== 详情 ====================

    /**
     * 获取动态记录详情（含佐证材料、版本历史）
     */
    public ActivityDetailResponse getDetail(ActivityTypeEnum type, Long activityId, Long userId) {
        return switch (type) {
            case ARCHIVE -> {
                Archive a = archiveRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案记录不存在"));
                checkOwnership(a.getUserId(), userId);
                yield toDetail(a);
            }
            case AWARD -> {
                AwardApplication a = awardApplicationRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "奖项记录不存在"));
                checkOwnership(a.getUserId(), userId);
                yield toDetail(a);
            }
            case CAREER_PLAN -> {
                CareerPlan p = careerPlanRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "规划记录不存在"));
                checkOwnership(p.getUserId(), userId);
                yield toDetail(p);
            }
        };
    }

    // ==================== 编辑 ====================

    /**
     * 编辑动态记录（仅限草稿/已退回状态）
     * <p>
     * 编辑后状态自动变为待审批(1)，版本号 +1，提交次数 +1。
     */
    /**
     * 编辑动态记录：编辑后状态自动变为待审批(1)，版本号 +1，提交次数 +1。
     * <p>
     * 前端提交后可能并发触发自动保存与编辑，两者写同一行会产生乐观锁冲突；
     * 这里用独立事务重试，避免把并发冲突直接暴露成「数据已被他人修改」。
     */
    @org.springframework.transaction.annotation.Transactional(
            propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public ActivityStatusResponse edit(ActivityTypeEnum type, Long activityId, ActivityEditBody body, Long userId) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactionTemplate.execute(status -> switch (type) {
                    case ARCHIVE -> editArchive(activityId, body, userId);
                    case AWARD -> editAward(activityId, body, userId);
                    case CAREER_PLAN -> editCareerPlan(activityId, body, userId);
                });
            } catch (ObjectOptimisticLockingFailureException e) {
                if (attempt >= 3) {
                    log.warn("动态记录编辑连续乐观锁冲突: type={}, id={}", type, activityId);
                    throw new BusinessException(ResultCode.DATA_VERSION_CONFLICT, "数据保存冲突，请刷新页面后重试");
                }
                log.info("动态记录编辑乐观锁冲突，第 {} 次重试: type={}, id={}", attempt, type, activityId);
            }
        }
    }

    // ==================== 删除 ====================

    /**
     * 软删除动态记录（仅限草稿/已退回状态）
     */
    @Transactional
    public void delete(ActivityTypeEnum type, Long activityId, Long userId) {
        switch (type) {
            case ARCHIVE -> {
                Archive a = archiveRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案记录不存在"));
                checkOwnership(a.getUserId(), userId);
                checkDeletable(a.getStatus());
                unbindFiles(AttachmentBizTypeEnum.ARCHIVE.getValue(), activityId);
                archiveRepository.softDeleteById(activityId, LocalDateTime.now());
            }
            case AWARD -> {
                AwardApplication a = awardApplicationRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "奖项记录不存在"));
                checkOwnership(a.getUserId(), userId);
                checkDeletable(a.getStatus());
                unbindFiles(AttachmentBizTypeEnum.AWARD.getValue(), activityId);
                awardApplicationRepository.softDeleteById(activityId, LocalDateTime.now());
            }
            case CAREER_PLAN -> {
                CareerPlan p = careerPlanRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "规划记录不存在"));
                checkOwnership(p.getUserId(), userId);
                checkDeletable(p.getStatus());
                unbindFiles(AttachmentBizTypeEnum.CAREER_PLAN.getValue(), activityId);
                careerPlanRepository.softDeleteById(activityId, LocalDateTime.now());
            }
        }
    }

    // ==================== 撤回 ====================

    /**
     * 撤回申报（仅限待审批状态 → 草稿）
     */
    @Transactional
    public ActivityStatusResponse withdraw(ActivityTypeEnum type, Long activityId, Long userId) {
        return switch (type) {
            case ARCHIVE -> {
                Archive a = archiveRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案记录不存在"));
                checkOwnership(a.getUserId(), userId);
                checkWithdrawable(a.getStatus());
                a.setStatus(ApplyStatusEnum.REVOKED.getValue());
                a.getAuditInfo().setRevokedAt(LocalDateTime.now());
                archiveRepository.save(a);
                unbindFiles(AttachmentBizTypeEnum.ARCHIVE.getValue(), a.getId());
                List<Long> closedTaskIds = closeOpenApprovalTasks("Archive", a.getId());
                yield ActivityStatusResponse.builder()
                        .id(a.getId()).type("archive")
                        .status(ApplyStatusEnum.REVOKED.getValue()).statusLabel("已撤销")
                        .currentVersion(a.getAuditInfo().getCurrentVersion())
                        .submitCount(a.getAuditInfo().getSubmitCount())
                        .closedTaskIds(closedTaskIds).build();
            }
            case AWARD -> {
                AwardApplication a = awardApplicationRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "奖项记录不存在"));
                checkOwnership(a.getUserId(), userId);
                checkWithdrawable(a.getStatus());
                a.setStatus(ApplyStatusEnum.REVOKED.getValue());
                a.getAuditInfo().setRevokedAt(LocalDateTime.now());
                awardApplicationRepository.save(a);
                unbindFiles(AttachmentBizTypeEnum.AWARD.getValue(), a.getId());
                List<Long> closedTaskIds = closeOpenApprovalTasks("AwardApplication", a.getId());
                yield ActivityStatusResponse.builder()
                        .id(a.getId()).type("award")
                        .status(ApplyStatusEnum.REVOKED.getValue()).statusLabel("已撤销")
                        .currentVersion(a.getAuditInfo().getCurrentVersion())
                        .submitCount(a.getAuditInfo().getSubmitCount())
                        .closedTaskIds(closedTaskIds).build();
            }
            case CAREER_PLAN -> {
                CareerPlan p = careerPlanRepository.findById(activityId)
                        .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "规划记录不存在"));
                checkOwnership(p.getUserId(), userId);
                checkWithdrawable(p.getStatus());
                p.setStatus(ApplyStatusEnum.REVOKED.getValue());
                p.getAuditInfo().setRevokedAt(LocalDateTime.now());
                careerPlanRepository.save(p);
                unbindFiles(AttachmentBizTypeEnum.CAREER_PLAN.getValue(), p.getId());
                List<Long> closedTaskIds = closeOpenApprovalTasks("CareerPlan", p.getId());
                yield ActivityStatusResponse.builder()
                        .id(p.getId()).type("career_plan")
                        .status(ApplyStatusEnum.REVOKED.getValue()).statusLabel("已撤销")
                        .currentVersion(p.getAuditInfo().getCurrentVersion())
                        .submitCount(p.getAuditInfo().getSubmitCount())
                        .closedTaskIds(closedTaskIds).build();
            }
        };
    }

    /**
     * 删除/撤销申报时解除附件关联：文件回到暂存态（file_status=1，清空 biz_type/biz_id），
     * 并重置临时过期时间；暂存文件可再次绑定其他申报，超期后由临时文件清理回收。
     */
    private void unbindFiles(String bizType, Long bizId) {
        List<AttachmentRelation> files = attachmentRelationRepository.findByBizTypeAndBizId(bizType, bizId);
        if (files.isEmpty()) {
            return;
        }
        LocalDateTime tempExpireAt = LocalDateTime.now().plusHours(ossProperties.getTempExpireHours());
        for (AttachmentRelation file : files) {
            file.setBizType(null);
            file.setBizId(null);
            file.setFileStatus(FileStatusEnum.TEMP.getValue());
            file.setTempExpireAt(tempExpireAt);
            attachmentRelationRepository.save(file);
        }
    }

    /**
     * 关闭指定申报下所有未完成（status=1）的审批任务及其流程实例（与撤回同一事务）。
     * 已处理的待办保留历史，不在此处修改。
     */
    private List<Long> closeOpenApprovalTasks(String approvableType, Long approvableId) {
        List<PendingApproval> openTasks = pendingApprovalRepository
                .findByApprovableTypeAndApprovableIdAndStatus(
                        approvableType, approvableId, ApplyStatusEnum.PENDING.getValue());
        if (openTasks.isEmpty()) {
            return Collections.emptyList();
        }
        LocalDateTime now = LocalDateTime.now();
        List<Long> closedTaskIds = new ArrayList<>(openTasks.size());
        Set<Long> instanceIds = new HashSet<>();
        for (PendingApproval task : openTasks) {
            task.setStatus(ApplyStatusEnum.REVOKED.getValue());
            pendingApprovalRepository.save(task);
            closedTaskIds.add(task.getId());
            instanceIds.add(task.getInstanceId());
        }
        // 立即 flush：与审批并发时在此处触发乐观锁冲突，避免后写覆盖
        try {
            pendingApprovalRepository.flush();
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new BusinessException(ResultCode.DATA_VERSION_CONFLICT,
                    "该申报正在被审核，请刷新后重试");
        }
        for (Long instanceId : instanceIds) {
            approvalInstanceRepository.findById(instanceId).ifPresent(inst -> {
                inst.setStatus(ApprovalInstanceStatusEnum.REVOKED.getValue());
                inst.setCompletedAt(now);
                approvalInstanceRepository.save(inst);
            });
        }
        return closedTaskIds;
    }

    // ==================== 私有：筛选匹配 ====================

    private boolean matchesFilter(ActivityListItemResponse item, ActivityListRequest req) {
        if (Boolean.TRUE.equals(req.getExcludeDraft())
                && Integer.valueOf(ApplyStatusEnum.DRAFT.getValue()).equals(item.getStatus())) {
            return false;
        }
        if (req.getStatus() != null && !req.getStatus().equals(item.getStatus())) return false;
        if (req.getArchiveType() != null && !req.getArchiveType().isEmpty()
                && !req.getArchiveType().equals(item.getArchiveType())) return false;
        if (req.getSemesterId() != null && !req.getSemesterId().equals(item.getSemesterId())) return false;
        // keyword 同时匹配标题与动态内容（前端列表仅展示 content，不展示 title，
        // 若只匹配 title，用户搜索页面上可见的文字会得到"搜不出任何结果"的体验）
        if (req.getKeyword() != null && !req.getKeyword().isEmpty()) {
            String keyword = req.getKeyword().toLowerCase();
            boolean hitTitle = item.getTitle() != null && item.getTitle().toLowerCase().contains(keyword);
            boolean hitContent = item.getContent() != null && item.getContent().toLowerCase().contains(keyword);
            if (!hitTitle && !hitContent) return false;
        }
        return true;
    }

    // ==================== 私有：实体 → 列表项 DTO ====================

    private ActivityListItemResponse toListItem(Archive a) {
        ApplyStatusEnum s = ApplyStatusEnum.of(a.getStatus());
        var ai = nullSafe(a.getAuditInfo());
        ArchiveTypeEnum at = ArchiveTypeEnum.of(a.getArchiveType());
        return ActivityListItemResponse.builder()
                .id(a.getId()).type("archive")
                .archiveType(a.getArchiveType())
                .archiveTypeLabel(at != null ? at.getLabel() : null)
                .title(a.getTitle())
                .content(buildContent("archive", a.getArchiveType()))
                .status(a.getStatus()).statusLabel(s.getLabel())
                .semesterId(a.getSemesterId())
                .semesterName(lookupSemesterName(a.getSemesterId()))
                .submitTime(format(ai.getSubmittedAt()))
                .currentVersion(ai.getCurrentVersion())
                .submitCount(ai.getSubmitCount())
                .canEdit(s == ApplyStatusEnum.DRAFT || s == ApplyStatusEnum.REJECTED)
                .canDelete(s == ApplyStatusEnum.DRAFT || s == ApplyStatusEnum.REJECTED || s == ApplyStatusEnum.REVOKED)
                .canWithdraw(s == ApplyStatusEnum.PENDING)
                .build();
    }

    private ActivityListItemResponse toListItem(AwardApplication a) {
        ApplyStatusEnum s = ApplyStatusEnum.of(a.getStatus());
        var ai = nullSafe(a.getAuditInfo());
        AwardTypeEnum at = AwardTypeEnum.of(a.getAwardType());

        // 科研之星按子表 primary_category 归一到前端子页签过滤别名，
        // 否则 research_star 无法匹配前端 research_project/software_copyright/published_paper 三个页签。
        String archiveType = a.getAwardType();
        String archiveTypeLabel = at != null ? at.getLabel() : null;
        if (at == AwardTypeEnum.RESEARCH_STAR) {
            String cat = researchStarRepository.findByApplicationId(a.getId())
                    .map(r -> r.getPrimaryCategory()).orElse(null);
            archiveType = researchStarArchiveType(cat);
            archiveTypeLabel = researchStarLabel(cat);
        }

        return ActivityListItemResponse.builder()
                .id(a.getId()).type("award")
                .archiveType(archiveType)
                .archiveTypeLabel(archiveTypeLabel)
                .title(a.getTitle())
                .content("奖项报名已提交")
                .status(a.getStatus()).statusLabel(s.getLabel())
                .semesterId(a.getSemesterId())
                .semesterName(lookupSemesterName(a.getSemesterId()))
                .submitTime(format(ai.getSubmittedAt()))
                .currentVersion(ai.getCurrentVersion())
                .submitCount(ai.getSubmitCount())
                .canEdit(s == ApplyStatusEnum.DRAFT || s == ApplyStatusEnum.REJECTED)
                .canDelete(s == ApplyStatusEnum.DRAFT || s == ApplyStatusEnum.REJECTED || s == ApplyStatusEnum.REVOKED)
                .canWithdraw(s == ApplyStatusEnum.PENDING)
                .build();
    }

    private ActivityListItemResponse toListItem(CareerPlan p) {
        ApplyStatusEnum s = ApplyStatusEnum.of(p.getStatus());
        var ai = nullSafe(p.getAuditInfo());
        return ActivityListItemResponse.builder()
                .id(p.getId()).type("career_plan")
                .title(p.getTitle())
                .content("职业规划已提交")
                .status(p.getStatus()).statusLabel(s.getLabel())
                .semesterId(p.getSemesterId())
                .semesterName(lookupSemesterName(p.getSemesterId()))
                .submitTime(format(ai.getSubmittedAt()))
                .currentVersion(ai.getCurrentVersion())
                .submitCount(ai.getSubmitCount())
                .canEdit(s == ApplyStatusEnum.DRAFT || s == ApplyStatusEnum.REJECTED)
                .canDelete(s == ApplyStatusEnum.DRAFT || s == ApplyStatusEnum.REJECTED || s == ApplyStatusEnum.REVOKED)
                .canWithdraw(s == ApplyStatusEnum.PENDING)
                .build();
    }

    /** 科研之星 primary_category → 前端子页签过滤别名（archiveType） */
    private static String researchStarArchiveType(String primaryCategory) {
        return switch (primaryCategory == null ? "" : primaryCategory) {
            case "project" -> "research_project";
            case "software_copyright" -> "software_copyright";
            case "published_paper" -> "published_paper";
            default -> AwardTypeEnum.RESEARCH_STAR.getValue();
        };
    }

    /** 科研之星 primary_category → 显示标签 */
    private static String researchStarLabel(String primaryCategory) {
        return switch (primaryCategory == null ? "" : primaryCategory) {
            case "project" -> "科研项目";
            case "software_copyright" -> "软件著作权";
            case "published_paper" -> "发表论文";
            default -> AwardTypeEnum.RESEARCH_STAR.getLabel();
        };
    }

    // ==================== 私有：实体 → 详情 DTO ====================

    private ActivityDetailResponse toDetail(Archive a) {
        ApplyStatusEnum s = ApplyStatusEnum.of(a.getStatus());
        ArchiveTypeEnum at = ArchiveTypeEnum.of(a.getArchiveType());
        return ActivityDetailResponse.builder()
                .id(a.getId()).type("archive")
                .archiveType(a.getArchiveType())
                .archiveTypeLabel(at != null ? at.getLabel() : null)
                .title(a.getTitle())
                .semesterId(a.getSemesterId())
                .semesterName(lookupSemesterName(a.getSemesterId()))
                .status(a.getStatus()).statusLabel(s.getLabel())
                .submitTime(format(a.getAuditInfo() != null ? a.getAuditInfo().getSubmittedAt() : null))
                .auditedAt(format(a.getAuditInfo() != null ? a.getAuditInfo().getAuditedAt() : null))
                .auditorId(a.getAuditInfo() != null ? a.getAuditInfo().getAuditorId() : null)
                .auditorName(resolveAuditorName(a.getAuditInfo()))
                .rejectedReason(a.getAuditInfo() != null ? a.getAuditInfo().getRejectedReason() : null)
                .correctionReason(a.getCorrectionReason())
                .currentVersion(a.getAuditInfo() != null ? a.getAuditInfo().getCurrentVersion() : null)
                .submitCount(a.getAuditInfo() != null ? a.getAuditInfo().getSubmitCount() : null)
                .detail(buildArchiveDetail(a))
                .evidenceFiles(queryFiles("archive", a.getId()))
                .approvalHistory(buildApprovalHistory("Archive", a.getId()))
                .versionHistory(queryVersionHistory(ModelVersionModelTypeEnum.ARCHIVE.getValue(), a.getId()))
                .build();
    }

    private ActivityDetailResponse toDetail(AwardApplication a) {
        ApplyStatusEnum s = ApplyStatusEnum.of(a.getStatus());
        AwardTypeEnum at = AwardTypeEnum.of(a.getAwardType());
        return ActivityDetailResponse.builder()
                .id(a.getId()).type("award")
                .archiveType(a.getAwardType())
                .archiveTypeLabel(at != null ? at.getLabel() : null)
                .title(a.getTitle())
                .semesterId(a.getSemesterId())
                .semesterName(lookupSemesterName(a.getSemesterId()))
                .status(a.getStatus()).statusLabel(s.getLabel())
                .submitTime(format(a.getAuditInfo() != null ? a.getAuditInfo().getSubmittedAt() : null))
                .auditedAt(format(a.getAuditInfo() != null ? a.getAuditInfo().getAuditedAt() : null))
                .auditorId(a.getAuditInfo() != null ? a.getAuditInfo().getAuditorId() : null)
                .auditorName(resolveAuditorName(a.getAuditInfo()))
                .rejectedReason(a.getAuditInfo() != null ? a.getAuditInfo().getRejectedReason() : null)
                .currentVersion(a.getAuditInfo() != null ? a.getAuditInfo().getCurrentVersion() : null)
                .submitCount(a.getAuditInfo() != null ? a.getAuditInfo().getSubmitCount() : null)
                .detail(buildAwardDetail(a))
                .evidenceFiles(queryFiles("award", a.getId()))
                .approvalHistory(buildApprovalHistory("AwardApplication", a.getId()))
                .versionHistory(queryVersionHistory(ModelVersionModelTypeEnum.AWARD_APPLICATION.getValue(), a.getId()))
                .build();
    }

    private ActivityDetailResponse toDetail(CareerPlan p) {
        ApplyStatusEnum s = ApplyStatusEnum.of(p.getStatus());
        return ActivityDetailResponse.builder()
                .id(p.getId()).type("career_plan")
                .title(p.getTitle())
                .semesterId(p.getSemesterId())
                .semesterName(lookupSemesterName(p.getSemesterId()))
                .status(p.getStatus()).statusLabel(s.getLabel())
                .submitTime(format(p.getAuditInfo() != null ? p.getAuditInfo().getSubmittedAt() : null))
                .auditedAt(format(p.getAuditInfo() != null ? p.getAuditInfo().getAuditedAt() : null))
                .auditorId(p.getAuditInfo() != null ? p.getAuditInfo().getAuditorId() : null)
                .auditorName(resolveAuditorName(p.getAuditInfo()))
                .rejectedReason(p.getAuditInfo() != null ? p.getAuditInfo().getRejectedReason() : null)
                .currentVersion(p.getAuditInfo() != null ? p.getAuditInfo().getCurrentVersion() : null)
                .submitCount(p.getAuditInfo() != null ? p.getAuditInfo().getSubmitCount() : null)
                .detail(buildCareerPlanDetail(p))
                .evidenceFiles(queryFiles("career_plan", p.getId()))
                .approvalHistory(buildApprovalHistory("CareerPlan", p.getId()))
                .versionHistory(queryVersionHistory(ModelVersionModelTypeEnum.CAREER_PLAN.getValue(), p.getId()))
                .build();
    }

    // ==================== 私有：编辑逻辑 ====================

    @Transactional
    private ActivityStatusResponse editArchive(Long activityId, ActivityEditBody body, Long userId) {
        Archive a = archiveRepository.findById(activityId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案记录不存在"));
        checkOwnership(a.getUserId(), userId);
        checkEditable(a.getStatus());

        if (body.getTitle() != null) a.setTitle(body.getTitle());
        if (body.getSemesterId() != null) a.setSemesterId(body.getSemesterId());
        if (body.getCourseCode() != null) a.setCourseCode(body.getCourseCode());
        if (body.getObtainedAt() != null) {
            // 编辑后即重新提交待审：获得时间须与所选学期匹配且不晚于当前日期
            requireEventTimeInSemester(a.getSemesterId(), body.getObtainedAt(), "获得时间");
            a.setObtainedAt(body.getObtainedAt());
        }
        if (body.getCorrectionReason() != null) a.setCorrectionReason(body.getCorrectionReason());

        // 编辑后即重新提交待审：与 submit* 入口保持同一查重口径，避免从动态编辑绕过查重
        applicationService.requireNoDuplicateOnResubmit(a);
        a.setStatus(1); // 编辑后 → 待审批
        a.getAuditInfo().setSubmittedAt(LocalDateTime.now());
        a.getAuditInfo().setSubmitCount(a.getAuditInfo().getSubmitCount() + 1);
        a.getAuditInfo().setCurrentVersion(a.getAuditInfo().getCurrentVersion() + 1);
        archiveRepository.save(a);
        approvalSubmitService.createApprovalTaskForArchive(a);

        return ActivityStatusResponse.builder()
                .id(a.getId()).type("archive")
                .status(a.getStatus())
                .statusLabel(ApplyStatusEnum.of(a.getStatus()).getLabel())
                .currentVersion(a.getAuditInfo().getCurrentVersion())
                .submitCount(a.getAuditInfo().getSubmitCount()).build();
    }

    /**
     * 事件时间（获得时间）必须落在所选学期范围内，且不能晚于当前日期。
     * 学期区间以后端 semesters.start_date / end_date 为准，小学期/暑期学期同样按实际配置校验。
     */
    private void requireEventTimeInSemester(Long semesterId, LocalDate eventTime, String label) {
        semesterEventTimeValidator.requireEventTimeInSemester(semesterId, eventTime, label, false);
    }

    /** 奖项子表事件时间与（变更后的）学期一致性校验：动态编辑入口改学期时调用 */
    private void requireAwardEventTimeInSemester(AwardApplication app) {
        String type = app.getAwardType();
        if (AwardTypeEnum.COMPETITION_STAR.getValue().equals(type)) {
            competitionStarRepository.findByApplicationId(app.getId()).ifPresent(ext ->
                    requireEventTimeInSemester(app.getSemesterId(), ext.getParticipatedAt(), "参赛时间"));
        } else if (AwardTypeEnum.INNOVATION_STAR.getValue().equals(type)) {
            innovationStarRepository.findByApplicationId(app.getId()).ifPresent(ext ->
                    requireEventTimeInSemester(app.getSemesterId(), ext.getRegisteredAt(), "注册时间"));
        } else if (AwardTypeEnum.RESEARCH_STAR.getValue().equals(type)) {
            researchStarRepository.findByApplicationId(app.getId()).ifPresent(rs -> {
                researchProjectRepository.findByResearchStarId(rs.getId()).forEach(p ->
                        requireEventTimeInSemester(app.getSemesterId(), p.getEstablishedAt(), "立项时间"));
                softwareCopyrightRepository.findByResearchStarId(rs.getId()).forEach(s ->
                        requireEventTimeInSemester(app.getSemesterId(), s.getApprovedAt(), "获批时间"));
                publishedPaperRepository.findByResearchStarId(rs.getId()).forEach(p ->
                        requireEventTimeInSemester(app.getSemesterId(), p.getPublishedAt(), "发表时间"));
            });
        }
    }

    @Transactional
    private ActivityStatusResponse editAward(Long activityId, ActivityEditBody body, Long userId) {
        AwardApplication a = awardApplicationRepository.findById(activityId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "奖项记录不存在"));
        checkOwnership(a.getUserId(), userId);
        checkEditable(a.getStatus());

        if (body.getTitle() != null) a.setTitle(body.getTitle());
        boolean semesterChanged = body.getSemesterId() != null && !body.getSemesterId().equals(a.getSemesterId());
        if (body.getSemesterId() != null) a.setSemesterId(body.getSemesterId());
        if (body.getAwardType() != null) a.setAwardType(body.getAwardType());
        if (body.getCertificateNo() != null) a.setCertificateNo(body.getCertificateNo());
        if (body.getIssuingUnit() != null) a.setIssuingUnit(body.getIssuingUnit());
        if (body.getValidUntil() != null) a.setValidUntil(body.getValidUntil());
        if (body.getParticipantRole() != null) a.setParticipantRole(body.getParticipantRole());

        // 改学期后必须与子表事件时间匹配，避免从动态编辑入口绕过学期校验
        if (semesterChanged) {
            requireAwardEventTimeInSemester(a);
        }

        // 编辑后即重新提交待审：与 submit* 入口保持同一查重口径，避免从动态编辑绕过查重
        awardService.requireNoDuplicateOnResubmit(a);
        a.setStatus(1);
        a.getAuditInfo().setSubmittedAt(LocalDateTime.now());
        a.getAuditInfo().setSubmitCount(a.getAuditInfo().getSubmitCount() + 1);
        a.getAuditInfo().setCurrentVersion(a.getAuditInfo().getCurrentVersion() + 1);
        awardApplicationRepository.save(a);
        approvalSubmitService.createApprovalTaskForAward(a);

        return ActivityStatusResponse.builder()
                .id(a.getId()).type("award")
                .status(a.getStatus())
                .statusLabel(ApplyStatusEnum.of(a.getStatus()).getLabel())
                .currentVersion(a.getAuditInfo().getCurrentVersion())
                .submitCount(a.getAuditInfo().getSubmitCount()).build();
    }

    @Transactional
    private ActivityStatusResponse editCareerPlan(Long activityId, ActivityEditBody body, Long userId) {
        CareerPlan p = careerPlanRepository.findById(activityId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "规划记录不存在"));
        checkOwnership(p.getUserId(), userId);
        checkEditable(p.getStatus());

        if (body.getTitle() != null) p.setTitle(body.getTitle());
        if (body.getSemesterId() != null) p.setSemesterId(body.getSemesterId());
        if (body.getContent() != null) p.setContent(body.getContent());
        if (body.getRequirement() != null) p.setRequirement(body.getRequirement());
        if (body.getProgressRate() != null) p.setProgressRate(body.getProgressRate());

        boolean draft = body.getIsDraft() != null && body.getIsDraft() == 1;
        if (draft) {
            // 仅保存草稿：置草稿并记录时间，不升版本、不重新提交、不生成审批任务
            p.setStatus(0);
            p.getAuditInfo().setDraftSavedAt(LocalDateTime.now());
        } else {
            // 编辑并重新提交：置待审批、升版本并生成教师端待审核任务
            p.setStatus(1);
            p.getAuditInfo().setSubmittedAt(LocalDateTime.now());
            p.getAuditInfo().setSubmitCount(p.getAuditInfo().getSubmitCount() + 1);
            p.getAuditInfo().setCurrentVersion(p.getAuditInfo().getCurrentVersion() + 1);
        }
        careerPlanRepository.save(p);
        approvalSubmitService.createApprovalTaskForCareerPlan(p);

        return ActivityStatusResponse.builder()
                .id(p.getId()).type("career_plan")
                .status(p.getStatus())
                .statusLabel(ApplyStatusEnum.of(p.getStatus()).getLabel())
                .currentVersion(p.getAuditInfo().getCurrentVersion())
                .submitCount(p.getAuditInfo().getSubmitCount()).build();
    }

    // ==================== 私有：权限与状态校验 ====================

    private void checkOwnership(Long entityUserId, Long currentUserId) {
        if (!entityUserId.equals(currentUserId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权访问该活动");
        }
    }

    private void checkEditable(Integer status) {
        if (status != 0 && status != 3) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅草稿或已退回状态的活动可编辑");
        }
    }

    private void checkDeletable(Integer status) {
        if (status != 0 && status != 3 && status != ApplyStatusEnum.REVOKED.getValue()) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅草稿、已退回或已撤销状态的活动可删除");
        }
    }

    private void checkWithdrawable(Integer status) {
        if (status != 1) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅待审批状态的活动可撤回");
        }
    }

    // ==================== 私有：工具方法 ====================

    /** 空安全获取 auditInfo，防止 Hibernate 将 @Embedded 置 null 导致 NPE */
    private static ArchiveAuditInfo nullSafe(ArchiveAuditInfo ai) {
        return ai != null ? ai : new ArchiveAuditInfo();
    }

    private String lookupSemesterName(Long semesterId) {
        if (semesterId == null) return null;
        return semesterRepository.findById(semesterId)
                .map(s -> s.getName())
                .orElse(null);
    }

    private List<ActivityDetailResponse.FileItem> queryFiles(String bizType, Long bizId) {
        List<AttachmentRelation> files = attachmentRelationRepository.findByBizTypeAndBizId(bizType, bizId);
        if (files.isEmpty()) return null;
        return files.stream().map(f -> ActivityDetailResponse.FileItem.builder()
                .fileId(f.getId())
                .fileName(f.getOriginalName())
                .fileSize(f.getFileSize())
                .build()).toList();
    }

    // ==================== 私有：详情构建 ====================

    /** 根据档案类型构建 detail 对象（查扩展表 + 字典标签） */
    private Map<String, Object> buildArchiveDetail(Archive a) {
        Map<String, Object> detail = new LinkedHashMap<>();
        String type = ArchiveTypeEnum.normalizeAlias(a.getArchiveType());
        if (type == null) return detail;

        // 通用字段
        if (a.getObtainedAt() != null) detail.put("obtainedTime", formatDate(a.getObtainedAt()));
        if (a.getCourseCode() != null) detail.put("courseCode", a.getCourseCode());

        // 查扩展表
        switch (type) {
            case "academic_competition" -> competitionRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("competitionName", ext.getCompetitionName());
                detail.put("competitionType", ext.getCompetitionType());
                detail.put("competitionTypeLabel", resolveLabel("competition_type", ext.getCompetitionType()));
                detail.put("awardLevel", ext.getAwardLevel());
                detail.put("awardLevelLabel", resolveLabel("award_level", ext.getAwardLevel()));
                detail.put("participantRole", ext.getParticipantRole());
                detail.put("participantRoleLabel", resolveLabel("participant_role", ext.getParticipantRole()));
                detail.put("certificateNo", ext.getCertificateNo());
            });
            case "scholarship" -> scholarshipRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("scholarshipName", ext.getScholarshipName());
                detail.put("scholarshipCategory", ext.getScholarshipCategory());
                detail.put("scholarshipCategoryLabel", resolveLabel("scholarship_category", ext.getScholarshipCategory()));
                detail.put("awardLevel", ext.getAwardLevel());
                detail.put("awardLevelLabel", resolveLabel("award_level", ext.getAwardLevel()));
            });
            case "innovation_entrepreneurship" -> innovationRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("companyName", ext.getCompanyName());
                detail.put("industryType", ext.getIndustryType());
                detail.put("industryTypeLabel", resolveLabel("industry_type", ext.getIndustryType()));
                detail.put("projectType", ext.getProjectType());
                detail.put("projectTypeLabel", resolveLabel("project_type", ext.getProjectType()));
                detail.put("participantRole", ext.getParticipantRole());
                detail.put("participantRoleLabel", resolveLabel("participant_role", ext.getParticipantRole()));
                if (ext.getRegisteredAt() != null) detail.put("registeredAt", formatDate(ext.getRegisteredAt()));
            });
            case "academic_research" -> researchRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("projectName", ext.getProjectName());
                detail.put("projectLevel", ext.getProjectLevel());
                detail.put("projectLevelLabel", resolveLabel("project_level", ext.getProjectLevel()));
                detail.put("projectType", ext.getProjectType());
                detail.put("projectTypeLabel", resolveLabel("project_type", ext.getProjectType()));
                detail.put("participantRole", ext.getParticipantRole());
                detail.put("participantRoleLabel", resolveLabel("participant_role", ext.getParticipantRole()));
                if (ext.getStartDate() != null) detail.put("startDate", formatDate(ext.getStartDate()));
                if (ext.getEndDate() != null) detail.put("endDate", formatDate(ext.getEndDate()));
            });
            case "honor_certificate" -> certificateRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("certificateType", ext.getCertificateType());
                detail.put("certificateTypeLabel", resolveLabel("certificate_type", ext.getCertificateType()));
                detail.put("certificateName", ext.getCertificateName());
                detail.put("certificateNo", ext.getCertificateNo());
                detail.put("issuingUnit", ext.getIssuingUnit());
                if (ext.getValidUntil() != null) detail.put("validUntil", formatDate(ext.getValidUntil()));
            });
            case "internship" -> internshipRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("companyName", ext.getCompanyName());
                detail.put("location", ext.getLocation());
                detail.put("position", ext.getPosition());
                if (ext.getStartDate() != null) detail.put("startDate", formatDate(ext.getStartDate()));
                if (ext.getEndDate() != null) detail.put("endDate", formatDate(ext.getEndDate()));
            });
            case "organization" -> organizationRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("orgLevel", ext.getOrgLevel());
                detail.put("orgLevelLabel", resolveLabel("org_level", ext.getOrgLevel()));
                detail.put("department", ext.getDepartment());
                detail.put("positionTitle", ext.getPositionTitle());
                if (ext.getStartDate() != null) detail.put("startDate", formatDate(ext.getStartDate()));
                if (ext.getEndDate() != null) detail.put("endDate", formatDate(ext.getEndDate()));
            });
            case "training_project" -> trainingProjectRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("projectName", ext.getProjectName());
                detail.put("projectContent", ext.getProjectContent());
                if (ext.getStartDate() != null) detail.put("startDate", formatDate(ext.getStartDate()));
                if (ext.getEndDate() != null) detail.put("endDate", formatDate(ext.getEndDate()));
            });
            case "social_practice" -> socialPracticeRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("activityName", ext.getActivityName());
                detail.put("practiceLocation", ext.getPracticeLocation());
                detail.put("practiceUnit", ext.getPracticeUnit());
                detail.put("participantRole", ext.getParticipantRole());
                detail.put("participantRoleLabel", resolveLabel("participant_role", ext.getParticipantRole()));
                if (ext.getStartDate() != null) detail.put("startDate", formatDate(ext.getStartDate()));
                if (ext.getEndDate() != null) detail.put("endDate", formatDate(ext.getEndDate()));
                if (ext.getVolunteerHours() != null) detail.put("volunteerHours", ext.getVolunteerHours());
            });
            case "book_review" -> bookReviewRepository.findByArchiveId(a.getId()).ifPresent(ext -> {
                detail.put("bookName", ext.getBookName());
                if (ext.getReadMonth() != null) detail.put("readMonth", formatDate(ext.getReadMonth()));
                detail.put("reviewContent", ext.getReviewContent());
            });
        }
        return detail;
    }

    private Map<String, Object> buildAwardDetail(AwardApplication a) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("awardType", a.getAwardType());
        AwardTypeEnum at = AwardTypeEnum.of(a.getAwardType());
        if (at != null) detail.put("awardTypeLabel", at.getLabel());

        // 通用字段（证书编号、颁发单位、有效期、角色）
        if (a.getCertificateNo() != null) detail.put("certificateNo", a.getCertificateNo());
        if (a.getIssuingUnit() != null) detail.put("issuingUnit", a.getIssuingUnit());
        if (a.getValidUntil() != null) detail.put("validUntil", formatDate(a.getValidUntil()));
        if (a.getParticipantRole() != null) {
            detail.put("participantRole", a.getParticipantRole());
            detail.put("participantRoleLabel", resolveLabel("participant_role", a.getParticipantRole()));
        }

        // 各星类专属子表字段回填（与提交/编辑契约 body key 一致，round-trip）
        if (at != null) {
            switch (at) {
                case COMPETITION_STAR -> competitionStarRepository.findByApplicationId(a.getId()).ifPresent(ext -> {
                    if (ext.getCompetitionName() != null) detail.put("competitionName", ext.getCompetitionName());
                    if (ext.getParticipatedAt() != null) detail.put("participatedTime", formatDate(ext.getParticipatedAt()));
                    if (ext.getCompetitionLevel() != null) {
                        detail.put("competitionLevel", ext.getCompetitionLevel());
                        detail.put("competitionLevelLabel", resolveLabel("competition_level", ext.getCompetitionLevel()));
                    }
                    if (ext.getAwardLevel() != null) {
                        detail.put("awardLevel", ext.getAwardLevel());
                        detail.put("awardLevelLabel", resolveLabel("award_level", ext.getAwardLevel()));
                    }
                });
                case INNOVATION_STAR -> innovationStarRepository.findByApplicationId(a.getId()).ifPresent(ext -> {
                    if (ext.getCompanyName() != null) detail.put("companyName", ext.getCompanyName());
                    if (ext.getIndustryType() != null) {
                        detail.put("industryType", ext.getIndustryType());
                        detail.put("industryTypeLabel", resolveLabel("industry_type", ext.getIndustryType()));
                    }
                    if (ext.getApplicantRank() != null) detail.put("applicantRank", ext.getApplicantRank());
                    if (ext.getRegisteredAt() != null) detail.put("registeredTime", formatDate(ext.getRegisteredAt()));
                });
                case RESEARCH_STAR -> researchStarRepository.findByApplicationId(a.getId()).ifPresent(rs -> {
                    String cat = rs.getPrimaryCategory();
                    if ("project".equals(cat)) {
                        researchProjectRepository.findByResearchStarId(rs.getId()).stream().findFirst().ifPresent(p -> {
                            if (p.getProjectName() != null) detail.put("projectName", p.getProjectName());
                            if (p.getProjectLevel() != null) {
                                detail.put("projectLevel", p.getProjectLevel());
                                detail.put("projectLevelLabel", resolveLabel("project_level", p.getProjectLevel()));
                            }
                            if (p.getRankTotal() != null) detail.put("rankTotal", p.getRankTotal());
                            if (p.getEstablishedAt() != null) detail.put("establishedTime", formatDate(p.getEstablishedAt()));
                        });
                    } else if ("software_copyright".equals(cat)) {
                        softwareCopyrightRepository.findByResearchStarId(rs.getId()).stream().findFirst().ifPresent(sw -> {
                            if (sw.getSoftwareName() != null) detail.put("softwareName", sw.getSoftwareName());
                            if (sw.getRankTotal() != null) detail.put("rankTotal", sw.getRankTotal());
                            if (sw.getApprovedAt() != null) detail.put("approvedTime", formatDate(sw.getApprovedAt()));
                        });
                    } else if ("published_paper".equals(cat)) {
                        publishedPaperRepository.findByResearchStarId(rs.getId()).stream().findFirst().ifPresent(pp -> {
                            if (pp.getJournalName() != null) detail.put("journalName", pp.getJournalName());
                            if (pp.getPaperTitle() != null) detail.put("paperTitle", pp.getPaperTitle());
                            if (pp.getRankTotal() != null) detail.put("rankTotal", pp.getRankTotal());
                            if (pp.getPublishedAt() != null) detail.put("publishedTime", formatDate(pp.getPublishedAt()));
                        });
                    }
                });
            }
        }
        return detail;
    }

    private Map<String, Object> buildCareerPlanDetail(CareerPlan p) {
        Map<String, Object> detail = new LinkedHashMap<>();
        if (p.getContent() != null) detail.put("content", p.getContent());
        if (p.getRequirement() != null) detail.put("requirement", p.getRequirement());
        if (p.getProgressRate() != null) detail.put("progressRate", p.getProgressRate());
        if (p.getSource() != null) detail.put("source", p.getSource());
        if (p.getAiSuggestionId() != null) detail.put("aiSuggestionId", p.getAiSuggestionId());
        if (p.getRequireConfirm() != null) detail.put("requireConfirm", p.getRequireConfirm());

        // 审核/教师查看需要看到规划主体：目标 → 行动 → 里程碑及附件，
        // 以及阶段反思；否则教师只能看到一段概述，无法判断规划内容是否合理。
        detail.put("goals", buildCareerPlanGoals(p.getId()));
        detail.put("reflections", buildCareerPlanReflections(p.getId()));
        return detail;
    }

    /** 职业规划目标 → 行动 → 里程碑（含行动成果附件与里程碑证明文件） */
    private List<Map<String, Object>> buildCareerPlanGoals(Long planId) {
        List<Map<String, Object>> goalItems = new ArrayList<>();
        for (CareerGoal goal : careerGoalRepository.findByCareerPlanIdOrderBySortAsc(planId)) {
            Map<String, Object> goalItem = new LinkedHashMap<>();
            goalItem.put("id", goal.getId());
            goalItem.put("goalTitle", goal.getGoalTitle());
            goalItem.put("goalDesc", goal.getGoalDesc());
            goalItem.put("targetDate", formatDate(goal.getTargetDate()));
            goalItem.put("status", goal.getStatus());
            goalItem.put("statusLabel", CareerProgressStatusEnum.of(goal.getStatus()).getLabel());

            List<Map<String, Object>> actionItems = new ArrayList<>();
            for (CareerAction action : careerActionRepository.findByGoalIdOrderBySortAsc(goal.getId())) {
                Map<String, Object> actionItem = new LinkedHashMap<>();
                actionItem.put("id", action.getId());
                actionItem.put("actionTitle", action.getActionTitle());
                actionItem.put("actionDesc", action.getActionDesc());
                actionItem.put("status", action.getStatus());
                actionItem.put("statusLabel", CareerProgressStatusEnum.of(action.getStatus()).getLabel());
                actionItem.put("startDate", formatDate(action.getStartDate()));
                actionItem.put("endDate", formatDate(action.getEndDate()));
                actionItem.put("completionRate", action.getCompletionRate());

                List<Map<String, Object>> fileItems = new ArrayList<>();
                for (AttachmentRelation file : attachmentRelationRepository
                        .findByBizTypeAndBizId(AttachmentBizTypeEnum.CAREER_ACTION.getValue(), action.getId())) {
                    Map<String, Object> fileItem = new LinkedHashMap<>();
                    fileItem.put("fileId", file.getId());
                    fileItem.put("fileName", file.getOriginalName());
                    fileItems.add(fileItem);
                }
                actionItem.put("files", fileItems);

                List<Map<String, Object>> milestoneItems = new ArrayList<>();
                for (CareerMilestone milestone : careerMilestoneRepository
                        .findByActionIdOrderBySortAsc(action.getId())) {
                    Map<String, Object> milestoneItem = new LinkedHashMap<>();
                    milestoneItem.put("id", milestone.getId());
                    milestoneItem.put("milestoneTitle", milestone.getMilestoneTitle());
                    milestoneItem.put("milestoneDate", formatDate(milestone.getMilestoneDate()));
                    milestoneItem.put("isAchieved", milestone.getIsAchieved());
                    milestoneItem.put("proofFileId", milestone.getProofFileId());
                    if (milestone.getProofFileId() != null) {
                        attachmentRelationRepository.findById(milestone.getProofFileId())
                                .ifPresent(proof -> milestoneItem.put("proofFileName", proof.getOriginalName()));
                    }
                    milestoneItems.add(milestoneItem);
                }
                actionItem.put("milestones", milestoneItems);
                actionItems.add(actionItem);
            }
            goalItem.put("actions", actionItems);
            goalItems.add(goalItem);
        }
        return goalItems;
    }

    /** 职业规划阶段反思 */
    private List<Map<String, Object>> buildCareerPlanReflections(Long planId) {
        return careerReflectionRepository.findByCareerPlanIdOrderByCreatedAtAsc(planId).stream()
                .map(r -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", r.getId());
                    item.put("reflectionContent", r.getReflectionContent());
                    item.put("createdAt", format(r.getCreatedAt()));
                    return item;
                })
                .collect(Collectors.toList());
    }

    /** 查审核人姓名 */
    /**
     * 构建审批历史（学生端活动详情展示逐条审批进度）。
     * <p>
     * 取该申报最近一次审批实例的节点记录，仅输出已产生动作（通过/退回/转交/跳过）的节点；
     * 待审核节点不展示，避免把「尚未处理」误当成审计结果。
     */
    private List<ActivityDetailResponse.ApprovalHistoryItem> buildApprovalHistory(
            String approvableType, Long approvableId) {
        List<ApprovalInstance> instances = approvalInstanceRepository
                .findByApprovableTypeAndApprovableIdOrderByIdDesc(approvableType, approvableId);
        if (instances.isEmpty()) {
            return Collections.emptyList();
        }
        Long instanceId = instances.get(0).getId();
        Map<Long, String> names = new HashMap<>();
        return approvalNodeRepository.findByInstanceIdOrderByStepNoAsc(instanceId).stream()
                .filter(n -> n.getAction() != null)
                .map(n -> ActivityDetailResponse.ApprovalHistoryItem.builder()
                        .stepNo(n.getStepNo())
                        .stepName(n.getStepName())
                        .auditorName(resolveUserName(n.getActualAuditorId() != null
                                ? n.getActualAuditorId() : n.getAssignedAuditorId(), names))
                        .action(n.getAction())
                        .actionLabel(ApprovalNodeActionEnum.of(n.getAction()).getLabel())
                        .comment(n.getComment())
                        .completedAt(format(n.getCompletedAt()))
                        .build())
                .collect(Collectors.toList());
    }

    private String resolveUserName(Long userId, Map<Long, String> cache) {
        if (userId == null) return null;
        return cache.computeIfAbsent(userId,
                id -> userRepository.findById(id).map(User::getName).orElse(null));
    }

    private String resolveAuditorName(ArchiveAuditInfo audit) {        if (audit == null || audit.getAuditorId() == null) return null;
        return userRepository.findById(audit.getAuditorId())
                .map(u -> u.getName())
                .orElse(null);
    }

    /** 查版本历史 */
    private List<ActivityDetailResponse.VersionHistoryItem> queryVersionHistory(String modelType, Long modelId) {
        List<ModelVersion> versions = modelVersionRepository
                .findByModelTypeAndModelIdOrderByVersionAsc(modelType, modelId);
        if (versions.isEmpty()) return Collections.emptyList();
        return versions.stream()
                .map(v -> ActivityDetailResponse.VersionHistoryItem.builder()
                        .version(v.getVersion())
                        .title(v.getTitle())
                        .status(v.getStatus())
                        .statusLabel(v.getStatus() != null ? ApplyStatusEnum.of(v.getStatus()).getLabel() : null)
                        .createdAt(format(v.getCreatedAt()))
                        .build())
                .collect(Collectors.toList());
    }

    /** 字典标签解析（dict_type → dict_code → dict_name） */
    private String resolveLabel(String dictType, String dictCode) {
        if (dictType == null || dictCode == null) return null;
        return dictionaryRepository.findActiveByDictType(dictType).stream()
                .filter(d -> dictCode.equals(d.getDictCode()))
                .findFirst()
                .map(Dictionary::getDictName)
                .orElse(null);
    }

    /** 列表 content 生成 */
    private String buildContent(String type, String archiveType) {
        if ("archive".equals(type)) {
            ArchiveTypeEnum at = ArchiveTypeEnum.of(archiveType);
            return (at != null ? at.getLabel() : "档案") + "申报已提交";
        }
        if ("award".equals(type)) return "奖项报名已提交";
        if ("career_plan".equals(type)) return "职业规划已提交";
        return null;
    }

    private static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private static String format(LocalDateTime dt) {
        if (dt == null) return null;
        return dt.atZone(java.time.ZoneId.of("Asia/Shanghai")).format(DTF);
    }

    private static String formatDate(java.time.LocalDate d) {
        if (d == null) return null;
        return d.toString();
    }

    // ==================== 编辑请求体（内嵌 POJO） ====================

    /**
     * 编辑请求体：只包含可编辑字段，Controller 用 @RequestBody 绑定。
     * 服务端按 type 选择相关字段，null 字段不覆盖原值。
     */
    @lombok.Data
    public static class ActivityEditBody {
        private String title;
        private Long semesterId;
        // Archive 专用
        private String courseCode;
        private java.time.LocalDate obtainedAt;
        private String correctionReason;
        // Award 专用
        private String awardType;
        private String certificateNo;
        private String issuingUnit;
        private java.time.LocalDate validUntil;
        private String participantRole;
        // CareerPlan 专用
        private String content;
        private String requirement;
        private Integer progressRate;
        /** 0=编辑并重新提交（默认，置待审批并升版本） 1=仅保存草稿（置草稿，不升版本、不生成审批任务） */
        private Integer isDraft;
    }
}
