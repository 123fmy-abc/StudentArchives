package com.example.studentarchives.service.Lzw;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.entity.archive.*;
import com.example.studentarchives.entity.embed.ArchiveAuditInfo;
import com.example.studentarchives.entity.file.AttachmentRelation;
import com.example.studentarchives.entity.foundation.ArchiveTypeConfig;
import com.example.studentarchives.entity.foundation.FormSubmissionSnapshot;
import com.example.studentarchives.entity.foundation.FormTemplate;
import com.example.studentarchives.entity.org.Semester;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.entity.version.ModelVersion;
import com.example.studentarchives.enums.ApplyStatusEnum;
import com.example.studentarchives.enums.ArchiveTypeEnum;
import com.example.studentarchives.enums.AttachmentBizTypeEnum;
import com.example.studentarchives.enums.FileStatusEnum;
import com.example.studentarchives.enums.ModelVersionModelTypeEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.*;
import com.example.studentarchives.support.SemesterEventTimeValidator;
import com.example.studentarchives.service.Fmy.FormTemplateQueryService;
import com.example.studentarchives.service.Fmy.FormTemplateValidator;
import com.example.studentarchives.service.common.GuideAssembler;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Predicate;

/**
 * 个人档案信息申报服务
 * <p>
 * 提供 10 种档案类型的申报：学科竞赛、奖学金、创新创业、学术研究、
 * 荣誉证书、实习经历、组织履历、实训项目、社会实践、图书心得。
 * <p>
 * 复用 ProfileCareerPlanService 中的 bindFile / writeModelVersion 模式。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationService {

    private static final DateTimeFormatter ISO_WITH_ZONE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /**
     * 强查重档案类型：同一学生的同一成果只允许存在一条申报（待审批/已通过）。
     * 图书心得、社会实践、实习经历、组织履历可能合理重复，不走强拦截。
     */
    private static final Set<String> STRICT_DUPLICATE_ARCHIVE_TYPES = Set.of(
            ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue(),
            ArchiveTypeEnum.INNOVATION_ENTREPRENEURSHIP.getValue(),
            ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue(),
            ArchiveTypeEnum.SCHOLARSHIP.getValue(),
            ArchiveTypeEnum.HONOR_CERTIFICATE.getValue(),
            ArchiveTypeEnum.TRAINING_PROJECT.getValue());

    /**
     * 完全重复拦截类型：这些经历可能合法重复（多段实习、同一组织不同任期、同一活动多次参与、
     * 同一本书多篇心得），仅在关键字段完全一致时才拦截。
     */
    private static final Set<String> EXACT_DUPLICATE_ARCHIVE_TYPES = Set.of(
            ArchiveTypeEnum.INTERNSHIP.getValue(),
            ArchiveTypeEnum.ORGANIZATION.getValue(),
            ArchiveTypeEnum.SOCIAL_PRACTICE.getValue(),
            ArchiveTypeEnum.BOOK_REVIEW.getValue());

    private final ArchiveRepository archiveRepository;
    private final UserRepository userRepository;
    private final AttachmentRelationRepository attachmentRelationRepository;
    private final ModelVersionRepository modelVersionRepository;
    private final ArchiveTypeConfigRepository archiveTypeConfigRepository;
    private final DuplicateDetectionRuleRepository duplicateDetectionRuleRepository;

    // 10 个扩展表 Repository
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

    private final ObjectMapper objectMapper;
    private final ApprovalSubmitService approvalSubmitService;
    private final ArchiveCorrectionSnapshotService correctionSnapshotService;

    private final FormTemplateQueryService formTemplateQueryService;
    private final FormTemplateValidator formTemplateValidator;
    private final GuideAssembler guideAssembler;
    private final FormSubmissionSnapshotRepository formSubmissionSnapshotRepository;
    private final SemesterRepository semesterRepository;
    private final SemesterEventTimeValidator semesterEventTimeValidator;
    private final TransactionTemplate transactionTemplate;

    // ==================== 1. 学科竞赛 ====================

    @Transactional
    public ArchiveSubmitResponse submitCompetition(CompetitionSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getCompetitionName(), "竞赛名称");
        requireOnSubmit(draft, req.getCompetitionType(), "竞赛类型");
        requireOnSubmit(draft, req.getAwardLevel(), "获奖等级");
        requireOnSubmit(draft, req.getObtainedTime(), "获奖时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getObtainedTime(), "获奖时间", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoDuplicateArchiveOnSubmit(draft, userId, ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue(),
                req.getCompetitionName(), req.getObtainedTime(), req.getCertificateNo(), req.getArchiveId());

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue(), req.getCompetitionName(),
                req.getSemesterId(), req.getObtainedTime(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue(),
                req.getCompetitionName(), req.getSemesterId(), req.getObtainedTime(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveCompetition ext = new ArchiveCompetition();
        ext.setArchiveId(archive.getId());
        ext.setCompetitionName(req.getCompetitionName());
        ext.setCompetitionType(req.getCompetitionType());
        ext.setAwardLevel(req.getAwardLevel());
        ext.setParticipantRole(req.getParticipantRole());
        ext.setCertificateNo(req.getCertificateNo());
        competitionRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 2. 奖学金 ====================

    @Transactional
    public ArchiveSubmitResponse submitScholarship(ScholarshipSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getScholarshipName(), "奖学金名称");
        requireOnSubmit(draft, req.getScholarshipCategory(), "奖学金类别");
        requireOnSubmit(draft, req.getAwardLevel(), "获奖等级");
        requireOnSubmit(draft, req.getObtainedTime(), "获得时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getObtainedTime(), "获得时间", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoDuplicateArchiveOnSubmit(draft, userId, ArchiveTypeEnum.SCHOLARSHIP.getValue(),
                req.getScholarshipName(), req.getObtainedTime(), null, req.getArchiveId());

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.SCHOLARSHIP.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.SCHOLARSHIP.getValue(), req.getScholarshipName(),
                req.getSemesterId(), req.getObtainedTime(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.SCHOLARSHIP.getValue(),
                req.getScholarshipName(), req.getSemesterId(), req.getObtainedTime(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveScholarship ext = new ArchiveScholarship();
        ext.setArchiveId(archive.getId());
        ext.setScholarshipName(req.getScholarshipName());
        ext.setScholarshipCategory(req.getScholarshipCategory());
        ext.setAwardLevel(req.getAwardLevel());
        scholarshipRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.SCHOLARSHIP.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 3. 创新创业 ====================

    @Transactional
    public ArchiveSubmitResponse submitInnovation(InnovationSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getCompanyName(), "公司名称");
        requireOnSubmit(draft, req.getIndustryType(), "行业类型");
        requireOnSubmit(draft, req.getProjectType(), "项目类型");
        requireOnSubmit(draft, req.getRegisteredTime(), "注册时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getRegisteredTime(), "注册时间", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoDuplicateArchiveOnSubmit(draft, userId, ArchiveTypeEnum.INNOVATION_ENTREPRENEURSHIP.getValue(),
                req.getCompanyName(), req.getRegisteredTime(), null, req.getArchiveId());

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.INNOVATION_ENTREPRENEURSHIP.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.INNOVATION_ENTREPRENEURSHIP.getValue(), req.getCompanyName(),
                req.getSemesterId(), req.getRegisteredTime(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.INNOVATION_ENTREPRENEURSHIP.getValue(),
                req.getCompanyName(), req.getSemesterId(), req.getRegisteredTime(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveInnovation ext = new ArchiveInnovation();
        ext.setArchiveId(archive.getId());
        ext.setCompanyName(req.getCompanyName());
        ext.setIndustryType(req.getIndustryType());
        ext.setProjectType(req.getProjectType());
        ext.setParticipantRole(req.getParticipantRole());
        ext.setRegisteredAt(req.getRegisteredTime());
        innovationRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.INNOVATION_ENTREPRENEURSHIP.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 4. 学术研究 ====================

    @Transactional
    public ArchiveSubmitResponse submitResearch(ResearchSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getProjectName(), "项目名称");
        requireOnSubmit(draft, req.getProjectLevel(), "项目级别");
        requireOnSubmit(draft, req.getProjectType(), "项目类型");
        requireOnSubmit(draft, req.getStartDate(), "开始日期");
        requireOnSubmit(draft, req.getEndDate(), "结束日期");
        requireDateRange(req.getStartDate(), req.getEndDate(), "开始日期", "结束日期");
        // 仅允许申报已完成的研究：结束日期（计入获得时间）不得晚于当前时间，且须落在所选学期内
        requireEventTimeInSemester(req.getSemesterId(), req.getEndDate(), "结束日期", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoDuplicateArchiveOnSubmit(draft, userId, ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue(),
                req.getProjectName(), req.getEndDate(), null, req.getArchiveId());

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue(), req.getProjectName(),
                req.getSemesterId(), req.getEndDate(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue(),
                req.getProjectName(), req.getSemesterId(), req.getEndDate(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveResearch ext = new ArchiveResearch();
        ext.setArchiveId(archive.getId());
        ext.setProjectName(req.getProjectName());
        ext.setProjectLevel(req.getProjectLevel());
        ext.setProjectType(req.getProjectType());
        ext.setParticipantRole(req.getParticipantRole());
        ext.setStartDate(req.getStartDate());
        ext.setEndDate(req.getEndDate());
        researchRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 5. 荣誉证书 ====================

    @Transactional
    public ArchiveSubmitResponse submitCertificate(CertificateSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getCertificateName(), "证书名称");
        requireOnSubmit(draft, req.getCertificateType(), "证书类型");
        requireOnSubmit(draft, req.getObtainedTime(), "获得时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getObtainedTime(), "获得时间", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoDuplicateArchiveOnSubmit(draft, userId, ArchiveTypeEnum.HONOR_CERTIFICATE.getValue(),
                req.getCertificateName(), req.getObtainedTime(), req.getCertificateNo(), req.getArchiveId());

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.HONOR_CERTIFICATE.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.HONOR_CERTIFICATE.getValue(), req.getCertificateName(),
                req.getSemesterId(), req.getObtainedTime(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.HONOR_CERTIFICATE.getValue(),
                req.getCertificateName(), req.getSemesterId(), req.getObtainedTime(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveCertificate ext = new ArchiveCertificate();
        ext.setArchiveId(archive.getId());
        ext.setCertificateType(req.getCertificateType());
        ext.setCertificateName(req.getCertificateName());
        ext.setCertificateNo(req.getCertificateNo());
        ext.setIssuingUnit(req.getIssuingUnit());
        ext.setValidUntil(req.getValidUntil());
        certificateRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.HONOR_CERTIFICATE.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 6. 实习经历 ====================

    @Transactional
    public ArchiveSubmitResponse submitInternship(InternshipSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getCompanyName(), "公司名称");
        requireOnSubmit(draft, req.getLocation(), "实习地点");
        requireOnSubmit(draft, req.getPosition(), "实习岗位");
        requireOnSubmit(draft, req.getStartDate(), "开始时间");
        requireOnSubmit(draft, req.getEndDate(), "结束时间");
        // 数据库存在 ck_aint_date 约束，提前校验避免落入 500 兜底
        requireDateRange(req.getStartDate(), req.getEndDate(), "开始时间", "结束时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getStartDate(), "开始时间", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoExactDuplicateArchive(draft, userId, ArchiveTypeEnum.INTERNSHIP.getValue(), req.getArchiveId(),
                a -> internshipRepository.findByArchiveId(a.getId())
                        .map(e -> sameText(e.getCompanyName(), req.getCompanyName())
                                && sameText(e.getLocation(), req.getLocation())
                                && sameText(e.getPosition(), req.getPosition())
                                && Objects.equals(e.getStartDate(), req.getStartDate())
                                && Objects.equals(e.getEndDate(), req.getEndDate()))
                        .orElse(false));

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.INTERNSHIP.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.INTERNSHIP.getValue(), req.getCompanyName(),
                req.getSemesterId(), req.getStartDate(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.INTERNSHIP.getValue(),
                req.getCompanyName(), req.getSemesterId(), req.getStartDate(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveInternship ext = new ArchiveInternship();
        ext.setArchiveId(archive.getId());
        ext.setCompanyName(req.getCompanyName());
        ext.setLocation(req.getLocation());
        ext.setPosition(req.getPosition());
        ext.setStartDate(req.getStartDate());
        ext.setEndDate(req.getEndDate());
        internshipRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.INTERNSHIP.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 7. 组织履历 ====================

    @Transactional
    public ArchiveSubmitResponse submitOrganization(OrganizationSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getOrgLevel(), "组织级别");
        requireOnSubmit(draft, req.getDepartment(), "部门");
        requireOnSubmit(draft, req.getPositionTitle(), "职位名称");
        requireOnSubmit(draft, req.getStartDate(), "任职开始");
        requireOnSubmit(draft, req.getEndDate(), "任职结束");
        // 数据库存在 ck_ao_date 约束，提前校验避免落入 500 兜底
        requireDateRange(req.getStartDate(), req.getEndDate(), "任职开始", "任职结束");
        requireEventTimeInSemester(req.getSemesterId(), req.getStartDate(), "任职开始", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoExactDuplicateArchive(draft, userId, ArchiveTypeEnum.ORGANIZATION.getValue(), req.getArchiveId(),
                a -> organizationRepository.findByArchiveId(a.getId())
                        .map(e -> sameText(e.getOrgLevel(), req.getOrgLevel())
                                && sameText(e.getDepartment(), req.getDepartment())
                                && sameText(e.getPositionTitle(), req.getPositionTitle())
                                && Objects.equals(e.getStartDate(), req.getStartDate())
                                && Objects.equals(e.getEndDate(), req.getEndDate()))
                        .orElse(false));

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.ORGANIZATION.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.ORGANIZATION.getValue(), req.getPositionTitle(),
                req.getSemesterId(), req.getStartDate(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.ORGANIZATION.getValue(),
                req.getPositionTitle(), req.getSemesterId(), req.getStartDate(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveOrganization ext = new ArchiveOrganization();
        ext.setArchiveId(archive.getId());
        ext.setOrgLevel(req.getOrgLevel());
        ext.setDepartment(req.getDepartment());
        ext.setPositionTitle(req.getPositionTitle());
        ext.setStartDate(req.getStartDate());
        ext.setEndDate(req.getEndDate());
        organizationRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.ORGANIZATION.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 8. 实训项目 ====================

    @Transactional
    public ArchiveSubmitResponse submitTraining(TrainingSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getProjectName(), "项目名称");
        requireOnSubmit(draft, req.getProjectContent(), "项目内容");
        requireOnSubmit(draft, req.getStartDate(), "开始时间");
        requireOnSubmit(draft, req.getEndDate(), "结束时间");
        // 数据库存在 ck_atp_date 约束，提前校验避免落入 500 兜底
        requireDateRange(req.getStartDate(), req.getEndDate(), "开始时间", "结束时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getStartDate(), "开始时间", draft);
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoDuplicateArchiveOnSubmit(draft, userId, ArchiveTypeEnum.TRAINING_PROJECT.getValue(),
                req.getProjectName(), req.getStartDate(), null, req.getArchiveId());

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.TRAINING_PROJECT.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.TRAINING_PROJECT.getValue(), req.getProjectName(),
                req.getSemesterId(), req.getStartDate(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.TRAINING_PROJECT.getValue(),
                req.getProjectName(), req.getSemesterId(), req.getStartDate(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveTrainingProject ext = new ArchiveTrainingProject();
        ext.setArchiveId(archive.getId());
        ext.setProjectName(req.getProjectName());
        ext.setProjectContent(req.getProjectContent());
        ext.setStartDate(req.getStartDate());
        ext.setEndDate(req.getEndDate());
        trainingProjectRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.TRAINING_PROJECT.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 9. 社会实践 ====================

    @Transactional
    public ArchiveSubmitResponse submitPractice(PracticeSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getActivityName(), "活动名称");
        requireOnSubmit(draft, req.getPracticeLocation(), "活动地点");
        requireOnSubmit(draft, req.getPracticeUnit(), "组织单位");
        requireOnSubmit(draft, req.getStartDate(), "开始时间");
        requireOnSubmit(draft, req.getEndDate(), "结束时间");
        // 数据库存在 ck_asp_date 约束，提前校验避免落入 500 兜底
        requireDateRange(req.getStartDate(), req.getEndDate(), "开始时间", "结束时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getStartDate(), "开始时间", draft);
        requireNonNegativeVolunteerHours(req.getVolunteerHours());
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoExactDuplicateArchive(draft, userId, ArchiveTypeEnum.SOCIAL_PRACTICE.getValue(), req.getArchiveId(),
                a -> socialPracticeRepository.findByArchiveId(a.getId())
                        .map(e -> sameText(e.getActivityName(), req.getActivityName())
                                && sameText(e.getPracticeLocation(), req.getPracticeLocation())
                                && sameText(e.getPracticeUnit(), req.getPracticeUnit())
                                && Objects.equals(e.getStartDate(), req.getStartDate())
                                && Objects.equals(e.getEndDate(), req.getEndDate()))
                        .orElse(false));

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.SOCIAL_PRACTICE.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.SOCIAL_PRACTICE.getValue(), req.getActivityName(),
                req.getSemesterId(), req.getStartDate(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.SOCIAL_PRACTICE.getValue(),
                req.getActivityName(), req.getSemesterId(), req.getStartDate(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveSocialPractice ext = new ArchiveSocialPractice();
        ext.setArchiveId(archive.getId());
        ext.setActivityName(req.getActivityName());
        ext.setPracticeLocation(req.getPracticeLocation());
        ext.setPracticeUnit(req.getPracticeUnit());
        ext.setParticipantRole(req.getParticipantRole());
        ext.setStartDate(req.getStartDate());
        ext.setEndDate(req.getEndDate());
        ext.setVolunteerHours(req.getVolunteerHours());
        socialPracticeRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.SOCIAL_PRACTICE.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 10. 图书心得 ====================

    @Transactional
    public ArchiveSubmitResponse submitBookReview(BookReviewSubmitRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);
        boolean draft = isDraft(req.getIsDraft());
        LocalDateTime now = LocalDateTime.now();

        requireOnSubmit(draft, req.getSemesterId(), "学期ID");
        requireOnSubmit(draft, req.getBookName(), "书名");
        requireOnSubmit(draft, req.getReadMonth(), "阅读时间");
        requireEventTimeInSemester(req.getSemesterId(), req.getReadMonth(), "阅读时间", draft);
        requireOnSubmit(draft, req.getReviewContent(), "心得体会");
        requireEvidenceOnSubmit(draft, req.getEvidenceFileIds());
        requireNoExactDuplicateArchive(draft, userId, ArchiveTypeEnum.BOOK_REVIEW.getValue(), req.getArchiveId(),
                a -> bookReviewRepository.findByArchiveId(a.getId())
                        .map(e -> sameText(e.getBookName(), req.getBookName())
                                && Objects.equals(e.getReadMonth(), req.getReadMonth())
                                && sameText(e.getReviewContent(), req.getReviewContent()))
                        .orElse(false));

        FormTemplate template = validateByTemplate(schoolId, ArchiveTypeEnum.BOOK_REVIEW.getValue(), req, draft);

        ArchiveSubmitResponse merged = tryMergeExistingDraft(req.getArchiveId(), draft, userId,
                ArchiveTypeEnum.BOOK_REVIEW.getValue(), req.getBookName(),
                req.getSemesterId(), req.getReadMonth(), template, req, now);
        if (merged != null) {
            return merged;
        }

        Archive archive = createArchiveBase(schoolId, userId, ArchiveTypeEnum.BOOK_REVIEW.getValue(),
                req.getBookName(), req.getSemesterId(), req.getReadMonth(), draft, now);
        archive = archiveRepository.save(archive);

        ArchiveBookReview ext = new ArchiveBookReview();
        ext.setArchiveId(archive.getId());
        ext.setBookName(req.getBookName());
        ext.setReadMonth(req.getReadMonth());
        ext.setReviewContent(req.getReviewContent());
        bookReviewRepository.save(ext);

        bindFiles(req.getEvidenceFileIds(), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, schoolId, ArchiveTypeEnum.BOOK_REVIEW.getValue(), archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 自动保存草稿 ====================

    /**
     * 草稿自动保存（字段补丁语义，last-write-wins）。
     * <p>
     * 前端在输入、上传证书、定时器等时机可能并发触发多次自动保存，同用户的请求
     * 互相重叠时后提交方仍持有旧版本号，会在 flush 时抛乐观锁冲突——这是自我冲突，
     * 不应向用户报"数据已被他人修改"。此处每次尝试重载最新数据重新套用补丁，
     * 最多重试 3 次；仍冲突才向上抛 409。
     */
    public AutosaveResponse autosave(Long archiveId, Map<String, Object> body, Long userId) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactionTemplate.execute(status -> doAutosave(archiveId, body, userId));
            } catch (ObjectOptimisticLockingFailureException e) {
                if (attempt >= 3) {
                    log.warn("草稿自动保存连续乐观锁冲突: archiveId={}", archiveId);
                    throw new BusinessException(ResultCode.DATA_VERSION_CONFLICT, "保存冲突，请刷新页面后重试");
                }
                log.info("草稿自动保存乐观锁冲突，第 {} 次重试: archiveId={}", attempt, archiveId);
            }
        }
    }

    private AutosaveResponse doAutosave(Long archiveId, Map<String, Object> body, Long userId) {
        Archive archive = archiveRepository.findById(archiveId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案不存在"));
        checkOwnership(archive, userId);
        checkEditable(archive);

        LocalDateTime now = LocalDateTime.now();

        // 更新基表字段（仅更新 body 中提供的字段）
        if (body.containsKey("title")) {
            archive.setTitle((String) body.get("title"));
        }
        if (body.containsKey("semesterId")) {
            archive.setSemesterId(toLong(body.get("semesterId")));
        }
        if (body.containsKey("obtainedTime")) {
            LocalDate obtainedAt = parseDate((String) body.get("obtainedTime"));
            requireNotFuture(obtainedAt, "获得时间");
            archive.setObtainedAt(obtainedAt);
        } else if (ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue().equals(archive.getArchiveType())
                && body.containsKey("endDate")) {
            // 学术研究的取得时间与结束日期（结题时间）保持一致
            archive.setObtainedAt(parseDate((String) body.get("endDate")));
        }
        ArchiveAuditInfo audit = archive.getAuditInfo();
        if (audit == null) {
            audit = new ArchiveAuditInfo();
            archive.setAuditInfo(audit);
        }
        audit.setDraftSavedAt(now);

        // 是否从草稿提交（isDraft=0）；提交时才允许为成果墙草稿补建扩展表记录
        boolean submit = body.containsKey("isDraft") && toInt(body.get("isDraft")) == 0;

        // 更新扩展表（仅更新 body 中提供的字段）
        updateExtension(archive.getArchiveType(), archiveId, body, submit);

        // 佐证材料：自动保存/从草稿提交时按 evidenceFileIds 增量绑定
        // （bindFile 幂等，已绑定本档案的文件直接放行，草稿重复保存不会报错）
        if (body.containsKey("evidenceFileIds")) {
            bindFiles(toLongList(body.get("evidenceFileIds")), userId, archiveId);
        }

        // 如果从草稿提交，更新状态
        if (submit) {
            // 从草稿提交：与直接提交口径一致，获得时间必须落在所选学期内且不晚于当前日期
            requireArchiveEventTimeInSemester(archive, false);
            String certNo = body.get("certificateNo") != null ? String.valueOf(body.get("certificateNo")) : null;
            requireNoDuplicateArchiveOnSubmit(false, userId, archive.getArchiveType(),
                    archive.getTitle(), archive.getObtainedAt(), certNo, archive.getId());
            String exactCheckType = archive.getArchiveType();
            Long exactCheckId = archive.getId();
            requireNoExactDuplicateArchive(false, userId, exactCheckType, exactCheckId,
                    other -> isSameExtension(exactCheckType, exactCheckId, other.getId()));
            archive.setStatus(ApplyStatusEnum.PENDING.getValue());
            audit.setSubmittedAt(LocalDateTime.now());
            audit.setCurrentVersion(audit.getCurrentVersion() != null ? audit.getCurrentVersion() + 1 : 1);
            audit.setSubmitCount(audit.getSubmitCount() != null ? audit.getSubmitCount() + 1 : 1);
            archive = archiveRepository.save(archive);
            approvalSubmitService.createApprovalTaskForArchive(archive);
            return AutosaveResponse.builder()
                    .archiveId(archive.getId())
                    .status(archive.getStatus())
                    .statusLabel(ApplyStatusEnum.of(archive.getStatus()).getLabel())
                    .currentVersion(audit.getCurrentVersion())
                    .submitCount(audit.getSubmitCount())
                    .build();
        }

        archive = archiveRepository.save(archive);
        return AutosaveResponse.builder()
                .archiveId(archive.getId())
                .status(archive.getStatus())
                .statusLabel(ApplyStatusEnum.of(archive.getStatus()).getLabel())
                .savedAt(toIso(now))
                .build();
    }

    // ==================== 重复检测 ====================

    @Transactional(readOnly = true)
    public DuplicateCheckResponse duplicateCheck(DuplicateCheckRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = schoolId(user);

        DuplicateDetectionRule rule = duplicateDetectionRuleRepository
                .findFirstBySchoolIdAndArchiveTypeAndStatus(schoolId, req.getArchiveType(), 1)
                .orElse(null);

        if (rule == null) {
            return DuplicateCheckResponse.builder()
                    .hasDuplicate(false)
                    .similarItems(Collections.emptyList())
                    .suggestion("当前学校未配置该类型的重复检测规则")
                    .build();
        }

        // 解析检测字段
        List<String> detectFields;
        try {
            detectFields = objectMapper.readValue(rule.getDetectFields(),
                    new TypeReference<List<String>>() {});
        } catch (Exception e) {
            detectFields = Collections.emptyList();
        }

        // 查询同类型、同用户的待审批/已通过档案做简易比对（待审批同样会占用成果，必须参与查重）
        List<Archive> sameTypeArchives = archiveRepository.findByUserIdAndArchiveType(userId, req.getArchiveType());
        List<DuplicateCheckResponse.SimilarItem> similarItems = new ArrayList<>();

        for (Archive a : sameTypeArchives) {
            if (a.getStatus() == null
                    || (a.getStatus() != ApplyStatusEnum.PENDING.getValue()
                    && a.getStatus() != ApplyStatusEnum.APPROVED.getValue())) {
                continue;
            }
            // 简易精确匹配：请求检测字段值命中已有记录名称即视为相似
            boolean match = false;
            if (req.getFields() != null && !detectFields.isEmpty()) {
                String existedTitle = a.getTitle() != null ? a.getTitle() : "";
                for (String field : detectFields) {
                    Object inputVal = req.getFields().get(field);
                    if (inputVal != null && existedTitle.equalsIgnoreCase(inputVal.toString().trim())) {
                        match = true;
                        break;
                    }
                }
            }
            if (match) {
                similarItems.add(DuplicateCheckResponse.SimilarItem.builder()
                        .archiveId(a.getId())
                        .title(a.getTitle())
                        .status(a.getStatus())
                        .statusLabel(ApplyStatusEnum.of(a.getStatus()).getLabel())
                        .similarity(rule.getSimilarityThreshold() != null
                                ? rule.getSimilarityThreshold() : BigDecimal.ONE)
                        .build());
            }
        }

        boolean hasDuplicate = !similarItems.isEmpty();
        return DuplicateCheckResponse.builder()
                .hasDuplicate(hasDuplicate)
                .similarItems(similarItems)
                .suggestion(hasDuplicate ? "检测到疑似重复申报，请确认是否继续提交" : "未检测到重复申报")
                .build();
    }

    // ==================== 评选说明 ====================

    @Transactional(readOnly = true)
    public GuideAssembler.GuideResponse getGuide(String type, Long userId) {
        ArchiveTypeEnum typeEnum = ArchiveTypeEnum.of(type);
        if (typeEnum == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的档案类型：" + type);
        }
        // 评选说明按学校独立配置（V57）：取当前登录用户所属学校的配置，该校未配置时返回空说明
        Long schoolId = schoolId(loadUser(userId));
        ArchiveTypeConfig config = archiveTypeConfigRepository
                .findBySchoolIdAndArchiveTypeAndStatus(schoolId, type, 1)
                .orElse(null);

        return guideAssembler.assemble(
                typeEnum.getValue(),
                typeEnum.getLabel(),
                config != null ? config.getEvaluateDesc() : null,
                config != null ? config.getEvaluateRequirements() : null,
                config != null ? config.getEvaluateNotes() : null,
                config != null ? config.getApplyDesc() : null,
                config != null ? config.getIcon() : null,
                config != null ? config.getUpdatedAt() : null);
    }

    // ==================== 版本历史 ====================

    @Transactional(readOnly = true)
    public VersionHistoryResponse getVersions(Long archiveId, Long userId) {
        Archive archive = archiveRepository.findById(archiveId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案不存在"));
        checkOwnership(archive, userId);

        List<ModelVersion> versions = modelVersionRepository
                .findByModelTypeAndModelIdOrderByVersionAsc(
                        ModelVersionModelTypeEnum.ARCHIVE.getValue(), archiveId);

        Integer currentVersion = archive.getAuditInfo() != null ? archive.getAuditInfo().getCurrentVersion() : null;
        List<VersionItemResponse> list = new ArrayList<>();
        for (ModelVersion v : versions) {
            list.add(VersionItemResponse.builder()
                    .version(v.getVersion())
                    .title(v.getTitle())
                    .status(v.getStatus())
                    .statusLabel(v.getStatus() != null ? ApplyStatusEnum.of(v.getStatus()).getLabel() : null)
                    .rejectedReason(v.getChangeSummary())
                    .createdAt(toIso(v.getCreatedAt()))
                    .build());
        }
        return VersionHistoryResponse.builder()
                .currentVersion(currentVersion)
                .versions(list)
                .build();
    }

    // ==================== 更正已通过记录 ====================

    @Transactional
    public ArchiveSubmitResponse correction(Long archiveId, Map<String, Object> body, Long userId) {
        Archive original = archiveRepository.findById(archiveId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案不存在"));
        checkOwnership(original, userId);

        if (original.getStatus() == null || original.getStatus() != ApplyStatusEnum.APPROVED.getValue()) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅已通过状态的档案可以更正");
        }

        String correctionReason = (String) body.get("correctionReason");

        // 纠错语义固定为「原地更新并提交待审」：缺省 isDraft 视为提交（0），
        // 不再默认成草稿。若调用方显式传 isDraft=1 才存为草稿。
        boolean draft = isDraft(body.containsKey("isDraft") ? toInt(body.get("isDraft")) : 0);
        LocalDateTime now = LocalDateTime.now();

        // 先快照当前已通过版本（含扩展表），供驳回时还原
        correctionSnapshotService.writePreCorrectionSnapshot(original, userId);
        int preVersion = original.getAuditInfo() != null && original.getAuditInfo().getCurrentVersion() != null
                ? original.getAuditInfo().getCurrentVersion() : 1;

        // 原地应用修改：不新增记录，ID 不变、版本递增，避免同一条档案出现新旧两条已通过数据
        if (body.containsKey("title")) {
            original.setTitle((String) body.get("title"));
        }
        if (body.containsKey("semesterId")) {
            original.setSemesterId(toLong(body.get("semesterId")));
        }
        LocalDate correctedObtainedAt;
        if (body.containsKey("obtainedTime")) {
            correctedObtainedAt = parseDate((String) body.get("obtainedTime"));
        } else if (ArchiveTypeEnum.ACADEMIC_RESEARCH.getValue().equals(original.getArchiveType())
                && body.containsKey("endDate")) {
            // 学术研究的取得时间与结束日期（结题时间）保持一致
            correctedObtainedAt = parseDate((String) body.get("endDate"));
        } else {
            correctedObtainedAt = original.getObtainedAt();
        }
        requireNotFuture(correctedObtainedAt, "获得时间");
        original.setObtainedAt(correctedObtainedAt);
        original.setDuplicateCheckStatus(0);

        ArchiveAuditInfo audit = original.getAuditInfo() != null ? original.getAuditInfo() : new ArchiveAuditInfo();
        audit.setCurrentVersion(preVersion + 1);
        if (draft) {
            audit.setDraftSavedAt(now);
            original.setStatus(ApplyStatusEnum.DRAFT.getValue());
        } else {
            audit.setSubmittedAt(now);
            audit.setSubmitCount(audit.getSubmitCount() != null ? audit.getSubmitCount() + 1 : 1);
            original.setStatus(ApplyStatusEnum.PENDING.getValue());
        }
        original.setAuditInfo(audit);
        original.setCorrectionReason(correctionReason);
        archiveRepository.save(original);

        // 扩展表原地合并修改字段
        updateExtension(original.getArchiveType(), original.getId(), body, !draft);
        // 更正并提交时，按合并后的实际时间字段校验学期区间
        requireArchiveEventTimeInSemester(original, draft);

        bindFiles(body.containsKey("evidenceFileIds")
                ? toLongList(body.get("evidenceFileIds"))
                : Collections.emptyList(), userId, original.getId());
        writeArchiveVersion(original, userId);
        approvalSubmitService.createApprovalTaskForArchive(original);

        return buildResponse(original);
    }

    private ArchiveSubmitResponse tryMergeExistingDraft(Long archiveId, boolean draft, Long userId,
                                                        String archiveType, String title, Long semesterId,
                                                        LocalDate obtainedAt, FormTemplate template,
                                                        Object req, LocalDateTime now) {
        if (archiveId == null) {
            // 提交与草稿保存均做合并：未携带 archiveId 时，若存在同名草稿则原地更新，避免重复记录
            Archive draftArchive = findOpenDraft(userId, archiveType, title);
            if (draftArchive == null) {
                return null;
            }
            archiveId = draftArchive.getId();
        }
        return resubmitExisting(archiveId, archiveType, title, semesterId, obtainedAt, draft, template, req, userId, now);
    }

    private Archive findOpenDraft(Long userId, String archiveType, String title) {
        int draftStatus = ApplyStatusEnum.DRAFT.getValue();
        return archiveRepository.findByUserIdAndArchiveType(userId, archiveType).stream()
                .filter(a -> a.getStatus() != null && a.getStatus() == draftStatus)
                .filter(a -> title != null && title.equalsIgnoreCase(a.getTitle()))
                .max(java.util.Comparator.comparing(Archive::getId))
                .orElse(null);
    }

    /**
     * 编辑既有草稿/退回记录：按 archiveId 原地更新（不新增记录），版本 +1、状态按提交/草稿处理。
     * <p>
     * 用于 submit* 接口在请求携带 archiveId 时的更新语义，修复「编辑保存被实现为新建记录」：
     * 同一记录重复提交不会产生新行，ID 不变、版本递增。
     */
    private ArchiveSubmitResponse resubmitExisting(Long archiveId, String archiveType, String title,
                                                   Long semesterId, LocalDate obtainedAt, boolean draft,
                                                   FormTemplate template, Object req, Long userId, LocalDateTime now) {
        Archive archive = archiveRepository.findById(archiveId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "档案不存在"));
        checkOwnership(archive, userId);
        if (!archiveType.equals(archive.getArchiveType())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "档案类型与记录不匹配");
        }
        int status = archive.getStatus() == null ? -1 : archive.getStatus();
        if (status != ApplyStatusEnum.DRAFT.getValue() && status != ApplyStatusEnum.REJECTED.getValue()) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅草稿或已退回状态可编辑");
        }

        if (title != null) {
            archive.setTitle(title);
        }
        archive.setSemesterId(semesterId);
        archive.setObtainedAt(obtainedAt);

        ArchiveAuditInfo audit = archive.getAuditInfo() != null ? archive.getAuditInfo() : new ArchiveAuditInfo();
        if (draft) {
            archive.setStatus(ApplyStatusEnum.DRAFT.getValue());
            audit.setDraftSavedAt(now);
            audit.setSubmitCount(audit.getSubmitCount() != null ? audit.getSubmitCount() : 0);
            audit.setCurrentVersion(audit.getCurrentVersion() != null ? audit.getCurrentVersion() : 1);
        } else {
            archive.setStatus(ApplyStatusEnum.PENDING.getValue());
            audit.setSubmittedAt(now);
            audit.setSubmitCount(audit.getSubmitCount() != null ? audit.getSubmitCount() + 1 : 1);
            audit.setCurrentVersion(audit.getCurrentVersion() != null ? audit.getCurrentVersion() + 1 : 2);
        }
        archive.setAuditInfo(audit);
        syncLockVersionForOwnerSubmit(archiveId, archive);
        archive = archiveRepository.save(archive);

        // 更新扩展表（按字段名映射）+ 重新绑定附件 + 版本留痕 + 表单快照
        Map<String, Object> extFields = objectMapper.convertValue(req, Map.class);
        updateExtension(archiveType, archive.getId(), extFields, !draft);
        bindFiles(toLongList(extFields.get("evidenceFileIds")), userId, archive.getId());
        writeArchiveVersion(archive, userId);
        writeFormSnapshot(template, archive.getSchoolId(), archiveType, archive.getId(), req, userId);
        approvalSubmitService.createApprovalTaskForArchive(archive);

        return buildResponse(archive);
    }

    // ==================== 私有工具方法 ====================

    private User loadUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ResultCode.TOKEN_INVALID, "用户不存在"));
    }

    private Long schoolId(User user) {
        return user.getSchoolId() != null ? user.getSchoolId() : 1L;
    }

    private boolean isDraft(Integer isDraft) {
        return isDraft != null && isDraft == 1;
    }

    /**
     * 提交落库前的并发兜底：前端在提交请求仍在处理时可能触发自动保存，两者并发写同一行，
     * 后落库的一方会因乐观锁冲突误报「数据已被他人修改，请刷新后重试」。
     * 草稿/退回状态仅本人可编辑（checkOwnership 已校验），冲突写入者只可能是用户自己的自动保存，
     * 这里基于库中最新状态复核可编辑性，并同步最新乐观锁版本，实现同用户并发写的「最后写入者胜出」。
     * 行不存在或投影为空时保留当前版本，交由 save 按乐观锁正常兜底。
     */
    private void syncLockVersionForOwnerSubmit(Long archiveId, Archive archive) {
        Object[] fresh = archiveRepository.findStatusAndLockVersionById(archiveId);
        if (fresh == null || fresh.length < 2 || fresh[0] == null) {
            return;
        }
        int freshStatus = (Integer) fresh[0];
        if (freshStatus != ApplyStatusEnum.DRAFT.getValue() && freshStatus != ApplyStatusEnum.REJECTED.getValue()) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅草稿或已退回状态可编辑");
        }
        if (fresh[1] != null) {
            archive.setLockVersion((Integer) fresh[1]);
        }
    }

    /** 提交态必填校验：草稿放行；正式提交时字段为空则返回 400（PARAM_MISSING） */
    private void requireOnSubmit(boolean draft, Object value, String label) {
        if (draft) return;
        boolean blank = value == null
                || (value instanceof String s && s.isBlank());
        if (blank) {
            throw new BusinessException(ResultCode.PARAM_MISSING, label + "不能为空");
        }
    }

    /** 获得时间等日期不能晚于当前真实时间（未来时间），值为空时放行 */
    private void requireNotFuture(LocalDate value, String label) {
        if (value == null) return;
        if (value.isAfter(LocalDate.now())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, label + "不能大于当前时间");
        }
    }

    /**
     * 获奖/获得时间必须落在所选学期范围内，且不能晚于当前日期。
     * <p>
     * 学期区间以后端 {@code semesters.start_date / end_date} 为准（含小学期/暑期学期），
     * 不从学期名称硬编码月份，避免误拦；任一侧未配置时该边界放行。
     * 草稿只校验不能晚于当前日期，学期区间留待正式提交时校验；学期或时间为空时放行（由必填校验负责）。
     */
    private void requireEventTimeInSemester(Long semesterId, LocalDate eventTime, String label, boolean draft) {
        semesterEventTimeValidator.requireEventTimeInSemester(semesterId, eventTime, label, draft);
    }

    /**
     * 按档案类型取「获得时间」对应字段的最新值并校验学期区间。
     * 用于自动保存后提交、更正提交等已完成扩展表合并的路径；扩展表无记录时回退 archives.obtained_at。
     */
    private void requireArchiveEventTimeInSemester(Archive archive, boolean draft) {
        LocalDate eventTime = archive.getObtainedAt();
        String label = "获得时间";
        Long archiveId = archive.getId();
        String archiveType = archive.getArchiveType() != null ? archive.getArchiveType() : "";
        switch (archiveType) {
            case "innovation" -> {
                ArchiveInnovation ext = innovationRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getRegisteredAt() != null) {
                    eventTime = ext.getRegisteredAt();
                    label = "注册时间";
                }
            }
            case "research" -> {
                ArchiveResearch ext = researchRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getEndDate() != null) {
                    eventTime = ext.getEndDate();
                    label = "结束日期";
                }
            }
            case "internship" -> {
                ArchiveInternship ext = internshipRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getStartDate() != null) {
                    eventTime = ext.getStartDate();
                    label = "开始时间";
                }
            }
            case "organization" -> {
                ArchiveOrganization ext = organizationRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getStartDate() != null) {
                    eventTime = ext.getStartDate();
                    label = "任职开始";
                }
            }
            case "training_project" -> {
                ArchiveTrainingProject ext = trainingProjectRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getStartDate() != null) {
                    eventTime = ext.getStartDate();
                    label = "开始时间";
                }
            }
            case "social_practice" -> {
                ArchiveSocialPractice ext = socialPracticeRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getStartDate() != null) {
                    eventTime = ext.getStartDate();
                    label = "开始时间";
                }
            }
            case "book_review" -> {
                ArchiveBookReview ext = bookReviewRepository.findByArchiveId(archiveId).orElse(null);
                if (ext != null && ext.getReadMonth() != null) {
                    eventTime = ext.getReadMonth();
                    label = "阅读时间";
                }
            }
            default -> { }
        }
        requireEventTimeInSemester(archive.getSemesterId(), eventTime, label, draft);
    }

    /** 日期区间校验：任一侧为空时放行；两侧均有值时开始日期必须早于结束日期 */
    private void requireDateRange(LocalDate start, LocalDate end, String startLabel, String endLabel) {
        if (start == null || end == null) return;
        if (!start.isBefore(end)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, startLabel + "必须早于" + endLabel);
        }
    }

    /** 志愿时长校验：为空放行（表示不计时长/未填写），小于 0 拒绝，0 允许 */
    private void requireNonNegativeVolunteerHours(BigDecimal value) {
        if (value == null) return;
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "志愿时长不能为负数");
        }
    }

    /**
     * 提交态必填校验：各类申报正式提交时佐证材料至少上传 1 个文件；草稿放行。
     * 从成果墙选择的证书文件会作为 evidenceFileIds 传入，与普通佐证材料口径一致。
     */
    private void requireEvidenceOnSubmit(boolean draft, List<Long> evidenceFileIds) {
        if (draft) return;
        if (evidenceFileIds == null || evidenceFileIds.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "佐证材料不能为空");
        }
    }

    /**
     * 提交期强查重：同一学生、同一类型下，证书编号相同，或（名称 + 取得时间）相同的
     * 待审批/已通过记录视为重复，直接拦截提交。草稿、已退回、已撤销不参与比对。
     *
     * @param excludeArchiveId 编辑既有记录（草稿/退回后重新提交）时排除自身
     */
    private void requireNoDuplicateArchiveOnSubmit(boolean draft, Long userId, String archiveType,
                                                   String title, LocalDate obtainedAt,
                                                   String certificateNo, Long excludeArchiveId) {
        if (draft || !STRICT_DUPLICATE_ARCHIVE_TYPES.contains(archiveType)) {
            return;
        }
        String targetTitle = normalizeName(title);
        String targetCert = trimToNull(certificateNo);
        if (targetTitle == null) {
            return;
        }

        Archive duplicate = archiveRepository.findByUserIdAndArchiveType(userId, archiveType).stream()
                .filter(a -> excludeArchiveId == null || !excludeArchiveId.equals(a.getId()))
                .filter(a -> a.getStatus() != null
                        && (a.getStatus() == ApplyStatusEnum.PENDING.getValue()
                        || a.getStatus() == ApplyStatusEnum.APPROVED.getValue()))
                .filter(a -> {
                    String existingCert = archiveCertificateNo(a);
                    boolean sameCert = targetCert != null && existingCert != null
                            && targetCert.equalsIgnoreCase(existingCert);
                    // 证书只是补充维度：名称 + 获得时间相同同样视为重复，避免改证书编号绕过查重
                    boolean sameTime = obtainedAt == null || obtainedAt.equals(a.getObtainedAt());
                    boolean sameTitle = targetTitle.equals(normalizeName(a.getTitle()));
                    return sameCert || (sameTime && sameTitle);
                })
                .findFirst().orElse(null);

        if (duplicate != null) {
            String existingCert = archiveCertificateNo(duplicate);
            boolean byCert = targetCert != null && existingCert != null
                    && targetCert.equalsIgnoreCase(existingCert);
            String reason = byCert
                    ? "证书编号相同（" + existingCert + "）"
                    : "名称与获得时间相同（" + duplicate.getTitle() + "，"
                            + (duplicate.getObtainedAt() != null ? duplicate.getObtainedAt() : "时间未填") + "）";
            throw new BusinessException(ResultCode.BIZ_DUPLICATE_SUBMISSION,
                    "该成果已申报（记录ID：" + duplicate.getId() + "，判定依据：" + reason
                            + "），请勿重复提交；如需修改请编辑原记录或提交更正申请");
        }
    }

    /** 读取竞赛/证书扩展表中已保存的证书编号；其他类型没有证书编号 */
    private String archiveCertificateNo(Archive archive) {
        if (ArchiveTypeEnum.ACADEMIC_COMPETITION.getValue().equals(archive.getArchiveType())) {
            return competitionRepository.findByArchiveId(archive.getId())
                    .map(ArchiveCompetition::getCertificateNo).map(ApplicationService::trimToNull).orElse(null);
        }
        if (ArchiveTypeEnum.HONOR_CERTIFICATE.getValue().equals(archive.getArchiveType())) {
            return certificateRepository.findByArchiveId(archive.getId())
                    .map(ArchiveCertificate::getCertificateNo).map(ApplicationService::trimToNull).orElse(null);
        }
        return null;
    }

    /** 名称归一化：去除所有空白并忽略大小写，避免空格/大小写差异绕过查重 */
    private static String normalizeName(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.replaceAll("\\s+", "").toLowerCase();
        return normalized.isEmpty() ? null : normalized;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 完全重复校验（实习/组织/社会实践/图书心得）：扩展表关键字段全部一致才视为重复并拦截。
     * 这四类可能合法重复（多段实习、同一组织不同任期、同一活动多次参与、同书多篇心得）。
     */
    private void requireNoExactDuplicateArchive(boolean draft, Long userId, String archiveType,
                                                Long excludeArchiveId, Predicate<Archive> sameRecord) {
        if (draft || !EXACT_DUPLICATE_ARCHIVE_TYPES.contains(archiveType)) {
            return;
        }
        Archive duplicate = archiveRepository.findByUserIdAndArchiveType(userId, archiveType).stream()
                .filter(a -> excludeArchiveId == null || !excludeArchiveId.equals(a.getId()))
                .filter(a -> a.getStatus() != null
                        && (a.getStatus() == ApplyStatusEnum.PENDING.getValue()
                        || a.getStatus() == ApplyStatusEnum.APPROVED.getValue()))
                .filter(sameRecord)
                .findFirst().orElse(null);
        if (duplicate != null) {
            throw new BusinessException(ResultCode.BIZ_DUPLICATE_SUBMISSION,
                    "已存在内容完全相同的申报（记录ID：" + duplicate.getId() + "，名称：" + duplicate.getTitle()
                            + "），请勿重复提交；如需修改请编辑原记录");
        }
    }

    /**
     * 供动态编辑入口（PUT /activities/archive/{id}）复用：该入口会把记录直接置为待审批，
     * 必须与 submit* 保持同样的查重口径，否则可以从这里绕过查重重复提交。
     */
    public void requireNoDuplicateOnResubmit(Archive archive) {
        requireNoDuplicateArchiveOnSubmit(false, archive.getUserId(), archive.getArchiveType(),
                archive.getTitle(), archive.getObtainedAt(), null, archive.getId());
        requireNoExactDuplicateArchive(false, archive.getUserId(), archive.getArchiveType(), archive.getId(),
                other -> isSameExtension(archive.getArchiveType(), archive.getId(), other.getId()));
    }

    /** 扩展表关键字段逐项比对，用于草稿自动保存提交时的完全重复校验 */
    private boolean isSameExtension(String archiveType, Long leftArchiveId, Long rightArchiveId) {
        if (ArchiveTypeEnum.INTERNSHIP.getValue().equals(archiveType)) {
            return internshipRepository.findByArchiveId(leftArchiveId)
                    .flatMap(l -> internshipRepository.findByArchiveId(rightArchiveId)
                            .map(r -> sameText(l.getCompanyName(), r.getCompanyName())
                                    && sameText(l.getLocation(), r.getLocation())
                                    && sameText(l.getPosition(), r.getPosition())
                                    && Objects.equals(l.getStartDate(), r.getStartDate())
                                    && Objects.equals(l.getEndDate(), r.getEndDate())))
                    .orElse(false);
        }
        if (ArchiveTypeEnum.ORGANIZATION.getValue().equals(archiveType)) {
            return organizationRepository.findByArchiveId(leftArchiveId)
                    .flatMap(l -> organizationRepository.findByArchiveId(rightArchiveId)
                            .map(r -> sameText(l.getOrgLevel(), r.getOrgLevel())
                                    && sameText(l.getDepartment(), r.getDepartment())
                                    && sameText(l.getPositionTitle(), r.getPositionTitle())
                                    && Objects.equals(l.getStartDate(), r.getStartDate())
                                    && Objects.equals(l.getEndDate(), r.getEndDate())))
                    .orElse(false);
        }
        if (ArchiveTypeEnum.SOCIAL_PRACTICE.getValue().equals(archiveType)) {
            return socialPracticeRepository.findByArchiveId(leftArchiveId)
                    .flatMap(l -> socialPracticeRepository.findByArchiveId(rightArchiveId)
                            .map(r -> sameText(l.getActivityName(), r.getActivityName())
                                    && sameText(l.getPracticeLocation(), r.getPracticeLocation())
                                    && sameText(l.getPracticeUnit(), r.getPracticeUnit())
                                    && Objects.equals(l.getStartDate(), r.getStartDate())
                                    && Objects.equals(l.getEndDate(), r.getEndDate())))
                    .orElse(false);
        }
        if (ArchiveTypeEnum.BOOK_REVIEW.getValue().equals(archiveType)) {
            return bookReviewRepository.findByArchiveId(leftArchiveId)
                    .flatMap(l -> bookReviewRepository.findByArchiveId(rightArchiveId)
                            .map(r -> sameText(l.getBookName(), r.getBookName())
                                    && Objects.equals(l.getReadMonth(), r.getReadMonth())
                                    && sameText(l.getReviewContent(), r.getReviewContent())))
                    .orElse(false);
        }
        return false;
    }

    private static boolean sameText(String left, String right) {
        return Objects.equals(normalizeName(left), normalizeName(right));
    }

    private Archive createArchiveBase(Long schoolId, Long userId, String archiveType,
                                       String title, Long semesterId, LocalDate obtainedAt,
                                       boolean draft, LocalDateTime now) {
        Archive archive = new Archive();
        archive.setSchoolId(schoolId);
        archive.setUserId(userId);
        archive.setArchiveType(archiveType);
        archive.setTitle(title);
        archive.setSemesterId(semesterId);
        archive.setObtainedAt(obtainedAt);
        archive.setDuplicateCheckStatus(0);

        ArchiveAuditInfo audit = new ArchiveAuditInfo();
        audit.setCurrentVersion(1);
        audit.setSubmitCount(draft ? 0 : 1);
        if (draft) {
            archive.setStatus(ApplyStatusEnum.DRAFT.getValue());
            audit.setDraftSavedAt(now);
        } else {
            archive.setStatus(ApplyStatusEnum.PENDING.getValue());
            audit.setSubmittedAt(now);
        }
        archive.setAuditInfo(audit);
        return archive;
    }

    private void checkOwnership(Archive archive, Long userId) {
        if (!userId.equals(archive.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无操作权限");
        }
    }

    private void checkEditable(Archive archive) {
        Integer status = archive.getStatus();
        if (status == null || (status != ApplyStatusEnum.DRAFT.getValue()
                && status != ApplyStatusEnum.REJECTED.getValue())) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "仅草稿或已退回状态可编辑");
        }
    }

    private void bindFiles(List<Long> fileIds, Long userId, Long archiveId) {
        if (fileIds == null || fileIds.isEmpty()) return;
        for (Long fileId : fileIds) {
            bindFile(fileId, userId, AttachmentBizTypeEnum.ARCHIVE.getValue(), archiveId);
        }
    }

    private AttachmentRelation bindFile(Long fileId, Long userId, String bizType, Long bizId) {
        AttachmentRelation relation = attachmentRelationRepository.findByIdAndUserId(fileId, userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在"));
        if (relation.getDeletedAt() != null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在");
        }
        FileStatusEnum fileStatus = FileStatusEnum.of(relation.getFileStatus());
        // 幂等：已绑定同一申报（草稿重复保存 / 编辑重复提交）直接放行
        if (fileStatus == FileStatusEnum.BOUND
                && bizType.equals(relation.getBizType()) && bizId.equals(relation.getBizId())) {
            return relation;
        }
        // 成果墙证书文件：复制一份绑定到申报，证书自身仍保留原文件（成果墙封面不受影响）
        if (fileStatus == FileStatusEnum.BOUND
                && AttachmentBizTypeEnum.ACHIEVEMENT_CERTIFICATE.getValue().equals(relation.getBizType())) {
            return copyCertificateFile(relation, userId, bizType, bizId);
        }
        if (fileStatus == null || !fileStatus.isBindable()) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "文件已关联，不能重复绑定");
        }
        relation.setBizType(bizType);
        relation.setBizId(bizId);
        relation.setFileStatus(FileStatusEnum.BOUND.getValue());
        relation.setTempExpireAt(null);
        return attachmentRelationRepository.save(relation);
    }

    /**
     * 把成果墙证书文件复制为申报附件（共享同一 OSS 对象，按 file_path 去重保证幂等）。
     * <p>
     * 申报页「从成果墙选择」后，前端把证书的 evidenceFileIds 直接放进申报请求即可，
     * 无需新增 certificateId 参数，也不会把证书自身的文件移走。
     */
    private AttachmentRelation copyCertificateFile(AttachmentRelation source, Long userId,
                                                   String bizType, Long bizId) {
        Optional<AttachmentRelation> existing = attachmentRelationRepository
                .findByBizTypeAndBizId(bizType, bizId).stream()
                .filter(f -> Objects.equals(f.getFilePath(), source.getFilePath()))
                .findFirst();
        if (existing.isPresent()) {
            return existing.get();
        }
        AttachmentRelation copy = new AttachmentRelation();
        copy.setUserId(userId);
        copy.setBizType(bizType);
        copy.setBizId(bizId);
        copy.setFileCategory(source.getFileCategory());
        copy.setOriginalName(source.getOriginalName());
        copy.setFilePath(source.getFilePath());
        copy.setFileSize(source.getFileSize());
        copy.setMimeType(source.getMimeType());
        copy.setDisk(source.getDisk());
        copy.setConvertStatus(source.getConvertStatus() == null ? 0 : source.getConvertStatus());
        copy.setSortOrder(source.getSortOrder() == null ? 0 : source.getSortOrder());
        copy.setFileStatus(FileStatusEnum.BOUND.getValue());
        return attachmentRelationRepository.save(copy);
    }

    private void writeArchiveVersion(Archive archive, Long userId) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("id", archive.getId());
        snapshot.put("archiveType", archive.getArchiveType());
        snapshot.put("title", archive.getTitle());
        snapshot.put("semesterId", archive.getSemesterId());
        snapshot.put("obtainedAt", archive.getObtainedAt() != null ? archive.getObtainedAt().format(DATE_FMT) : null);
        snapshot.put("status", archive.getStatus());

        ArchiveAuditInfo audit = archive.getAuditInfo();
        int version = audit != null && audit.getCurrentVersion() != null ? audit.getCurrentVersion() : 1;
        // 幂等写入：草稿合并保存等场景版本号不递增，同版本已存在时更新快照，避免撞 uk_mv_version
        ModelVersion mv = modelVersionRepository
                .findByModelTypeAndModelIdAndVersion(ModelVersionModelTypeEnum.ARCHIVE.getValue(), archive.getId(), version)
                .orElseGet(ModelVersion::new);
        mv.setModelType(ModelVersionModelTypeEnum.ARCHIVE.getValue());
        mv.setModelId(archive.getId());
        mv.setVersion(version);
        mv.setTitle(archive.getTitle());
        mv.setDataSnapshot(writeJson(snapshot));
        mv.setStatus(archive.getStatus());
        mv.setCreatedBy(userId);
        modelVersionRepository.save(mv);
    }

    /**
     * 按档案模板校验提交请求。草稿直接放行；无启用模板时记警告日志并放行（向后兼容）。
     *
     * @return 生效模板；草稿或无模板时返回 null
     */
    private FormTemplate validateByTemplate(Long schoolId, String code, Object req, boolean draft) {
        if (draft) {
            return null;
        }
        FormTemplate template = formTemplateQueryService.resolveDefault(schoolId, "archive", code);
        if (template == null) {
            log.warn("未找到启用表单模板，跳过校验: schoolId={}, category=archive, code={}", schoolId, code);
            return null;
        }
        formTemplateValidator.validate(template, req);
        return template;
    }

    /**
     * 在业务写入成功后顺带落一份提交请求 DTO 的 JSON 快照（同一事务内）。无模板时不落快照。
     */
    private void writeFormSnapshot(FormTemplate template, Long schoolId, String code, Long businessId,
                                   Object req, Long userId) {
        if (template == null) {
            return;
        }
        FormSubmissionSnapshot s = new FormSubmissionSnapshot();
        s.setSchoolId(schoolId);
        s.setCategory("archive");
        s.setCode(code);
        s.setTemplateId(template.getId());
        s.setTemplateVersion(template.getVersion());
        s.setBusinessType("archive");
        s.setBusinessId(businessId);
        s.setCreatedBy(userId);
        try {
            s.setData(objectMapper.writeValueAsString(req));
        } catch (JsonProcessingException e) {
            throw new BusinessException(ResultCode.OPERATION_FAILED, "表单快照序列化失败");
        }
        formSubmissionSnapshotRepository.save(s);
    }

    @SuppressWarnings("unchecked")
    private void updateExtension(String archiveType, Long archiveId, Map<String, Object> body, boolean createIfMissing) {
        switch (archiveType) {
            case "academic_competition" -> {
                ArchiveCompetition ext = competitionRepository.findByArchiveId(archiveId).orElse(null);
                if (ext == null && createIfMissing) {
                    ext = new ArchiveCompetition();
                    ext.setArchiveId(archiveId);
                }
                if (ext != null) {
                    if (body.containsKey("competitionName")) ext.setCompetitionName((String) body.get("competitionName"));
                    if (body.containsKey("competitionType")) ext.setCompetitionType((String) body.get("competitionType"));
                    if (body.containsKey("awardLevel")) ext.setAwardLevel((String) body.get("awardLevel"));
                    if (body.containsKey("participantRole")) ext.setParticipantRole((String) body.get("participantRole"));
                    if (body.containsKey("certificateNo")) ext.setCertificateNo((String) body.get("certificateNo"));
                    competitionRepository.save(ext);
                }
            }
            case "scholarship" -> {
                scholarshipRepository.findByArchiveId(archiveId).ifPresent(ext -> {
                    if (body.containsKey("scholarshipName")) ext.setScholarshipName((String) body.get("scholarshipName"));
                    if (body.containsKey("scholarshipCategory")) ext.setScholarshipCategory((String) body.get("scholarshipCategory"));
                    if (body.containsKey("awardLevel")) ext.setAwardLevel((String) body.get("awardLevel"));
                    scholarshipRepository.save(ext);
                });
            }
            case "innovation_entrepreneurship" -> {
                innovationRepository.findByArchiveId(archiveId).ifPresent(ext -> {
                    if (body.containsKey("companyName")) ext.setCompanyName((String) body.get("companyName"));
                    if (body.containsKey("industryType")) ext.setIndustryType((String) body.get("industryType"));
                    if (body.containsKey("projectType")) ext.setProjectType((String) body.get("projectType"));
                    if (body.containsKey("participantRole")) ext.setParticipantRole((String) body.get("participantRole"));
                    if (body.containsKey("registeredTime")) ext.setRegisteredAt(parseDate((String) body.get("registeredTime")));
                    innovationRepository.save(ext);
                });
            }
            case "academic_research" -> {
                ArchiveResearch ext = researchRepository.findByArchiveId(archiveId).orElse(null);
                if (ext == null && createIfMissing) {
                    ext = new ArchiveResearch();
                    ext.setArchiveId(archiveId);
                }
                if (ext != null) {
                    if (body.containsKey("projectName")) ext.setProjectName((String) body.get("projectName"));
                    if (body.containsKey("projectLevel")) ext.setProjectLevel((String) body.get("projectLevel"));
                    if (body.containsKey("projectType")) ext.setProjectType((String) body.get("projectType"));
                    if (body.containsKey("participantRole")) ext.setParticipantRole((String) body.get("participantRole"));
                    if (body.containsKey("startDate")) ext.setStartDate(parseDate((String) body.get("startDate")));
                    if (body.containsKey("endDate")) ext.setEndDate(parseDate((String) body.get("endDate")));
                    requireDateRange(ext.getStartDate(), ext.getEndDate(), "开始日期", "结束日期");
                    requireNotFuture(ext.getEndDate(), "结束日期");
                    researchRepository.save(ext);
                }
            }
            case "honor_certificate" -> {
                ArchiveCertificate ext = certificateRepository.findByArchiveId(archiveId).orElse(null);
                if (ext == null && createIfMissing) {
                    ext = new ArchiveCertificate();
                    ext.setArchiveId(archiveId);
                }
                if (ext != null) {
                    if (body.containsKey("certificateType")) ext.setCertificateType((String) body.get("certificateType"));
                    if (body.containsKey("certificateName")) ext.setCertificateName((String) body.get("certificateName"));
                    if (body.containsKey("certificateNo")) ext.setCertificateNo((String) body.get("certificateNo"));
                    if (body.containsKey("issuingUnit")) ext.setIssuingUnit((String) body.get("issuingUnit"));
                    if (body.containsKey("validUntil")) ext.setValidUntil(parseDate((String) body.get("validUntil")));
                    certificateRepository.save(ext);
                }
            }
            case "internship" -> {
                internshipRepository.findByArchiveId(archiveId).ifPresent(ext -> {
                    if (body.containsKey("companyName")) ext.setCompanyName((String) body.get("companyName"));
                    if (body.containsKey("location")) ext.setLocation((String) body.get("location"));
                    if (body.containsKey("position")) ext.setPosition((String) body.get("position"));
                    if (body.containsKey("startDate")) ext.setStartDate(parseDate((String) body.get("startDate")));
                    if (body.containsKey("endDate")) ext.setEndDate(parseDate((String) body.get("endDate")));
                    internshipRepository.save(ext);
                });
            }
            case "organization" -> {
                organizationRepository.findByArchiveId(archiveId).ifPresent(ext -> {
                    if (body.containsKey("orgLevel")) ext.setOrgLevel((String) body.get("orgLevel"));
                    if (body.containsKey("department")) ext.setDepartment((String) body.get("department"));
                    if (body.containsKey("positionTitle")) ext.setPositionTitle((String) body.get("positionTitle"));
                    if (body.containsKey("startDate")) ext.setStartDate(parseDate((String) body.get("startDate")));
                    if (body.containsKey("endDate")) ext.setEndDate(parseDate((String) body.get("endDate")));
                    organizationRepository.save(ext);
                });
            }
            case "training_project" -> {
                ArchiveTrainingProject ext = trainingProjectRepository.findByArchiveId(archiveId).orElse(null);
                if (ext == null && createIfMissing) {
                    ext = new ArchiveTrainingProject();
                    ext.setArchiveId(archiveId);
                }
                if (ext != null) {
                    if (body.containsKey("projectName")) ext.setProjectName((String) body.get("projectName"));
                    if (body.containsKey("projectContent")) ext.setProjectContent((String) body.get("projectContent"));
                    if (body.containsKey("startDate")) ext.setStartDate(parseDate((String) body.get("startDate")));
                    if (body.containsKey("endDate")) ext.setEndDate(parseDate((String) body.get("endDate")));
                    trainingProjectRepository.save(ext);
                }
            }
            case "social_practice" -> {
                ArchiveSocialPractice ext = socialPracticeRepository.findByArchiveId(archiveId).orElse(null);
                if (ext == null && createIfMissing) {
                    ext = new ArchiveSocialPractice();
                    ext.setArchiveId(archiveId);
                }
                if (ext != null) {
                    if (body.containsKey("activityName")) ext.setActivityName((String) body.get("activityName"));
                    if (body.containsKey("practiceLocation")) ext.setPracticeLocation((String) body.get("practiceLocation"));
                    if (body.containsKey("practiceUnit")) ext.setPracticeUnit((String) body.get("practiceUnit"));
                    if (body.containsKey("participantRole")) ext.setParticipantRole((String) body.get("participantRole"));
                    if (body.containsKey("startDate")) ext.setStartDate(parseDate((String) body.get("startDate")));
                    if (body.containsKey("endDate")) ext.setEndDate(parseDate((String) body.get("endDate")));
                    if (body.containsKey("volunteerHours")) {
                        BigDecimal hours = toBigDecimal(body.get("volunteerHours"));
                        requireNonNegativeVolunteerHours(hours);
                        ext.setVolunteerHours(hours);
                    }
                    socialPracticeRepository.save(ext);
                }
            }
            case "book_review" -> {
                bookReviewRepository.findByArchiveId(archiveId).ifPresent(ext -> {
                    if (body.containsKey("bookName")) ext.setBookName((String) body.get("bookName"));
                    if (body.containsKey("readMonth")) ext.setReadMonth(parseDate((String) body.get("readMonth")));
                    if (body.containsKey("reviewContent")) ext.setReviewContent((String) body.get("reviewContent"));
                    bookReviewRepository.save(ext);
                });
            }
        }
    }

    private ArchiveSubmitResponse buildResponse(Archive archive) {
        ArchiveAuditInfo audit = archive.getAuditInfo();
        return ArchiveSubmitResponse.builder()
                .archiveId(archive.getId())
                .status(archive.getStatus())
                .statusLabel(ApplyStatusEnum.of(archive.getStatus()).getLabel())
                .currentVersion(audit != null ? audit.getCurrentVersion() : null)
                .submitCount(audit != null ? audit.getSubmitCount() : null)
                .build();
    }

    // ==================== 类型转换工具 ====================

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value, DATE_FMT);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "日期格式必须为yyyy-MM-dd");
        }
    }

    private Long toLong(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer toInt(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BigDecimal toBigDecimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal bd) return bd;
        try {
            return new BigDecimal(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private List<Long> toLongList(Object value) {
        if (value == null) return Collections.emptyList();
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(this::toLong)
                    .filter(Objects::nonNull)
                    .toList();
        }
        return Collections.emptyList();
    }

    private String toIso(LocalDateTime dt) {
        return dt != null ? dt.atZone(ZoneId.systemDefault()).format(ISO_WITH_ZONE) : null;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("序列化 JSON 失败", e);
            return null;
        }
    }

    // ==================== 内嵌 POJO：请求体 ====================

    @Data
    public static class CompetitionSubmitRequest {
        /** 可选：传则按该档案 ID 原地更新（编辑提交），不传则新建 */
        private Long archiveId;
        private Long semesterId;
        private LocalDate obtainedTime;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String competitionName;
        private String competitionType;
        private String awardLevel;
        private String participantRole;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class ScholarshipSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private LocalDate obtainedTime;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String scholarshipName;
        private String scholarshipCategory;
        private String awardLevel;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class InnovationSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private LocalDate registeredTime;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String companyName;
        private String industryType;
        private String projectType;
        private String participantRole;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class ResearchSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String projectName;
        private String projectLevel;
        private String projectType;
        private String participantRole;
        private LocalDate startDate;
        private LocalDate endDate;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class CertificateSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private LocalDate obtainedTime;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String certificateType;
        private String certificateName;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class InternshipSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String companyName;
        private String location;
        private String position;
        private LocalDate startDate;
        private LocalDate endDate;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class OrganizationSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String orgLevel;
        private String department;
        private String positionTitle;
        private LocalDate startDate;
        private LocalDate endDate;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class TrainingSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String projectName;
        private String projectContent;
        private LocalDate startDate;
        private LocalDate endDate;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class PracticeSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String activityName;
        private String practiceLocation;
        private String practiceUnit;
        private String participantRole;
        private LocalDate startDate;
        private LocalDate endDate;
        private BigDecimal volunteerHours;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    @Data
    public static class BookReviewSubmitRequest {
        private Long archiveId;
        private Long semesterId;
        private List<Long> evidenceFileIds;
        private Integer isDraft;
        private String bookName;
        private LocalDate readMonth;
        private String reviewContent;
        private String certificateNo;
        private String issuingUnit;
        private LocalDate validUntil;
    }

    // ==================== 内嵌 POJO：响应体 ====================

    @Data
    @Builder
    public static class ArchiveSubmitResponse {
        private Long archiveId;
        private Integer status;
        private String statusLabel;
        private Integer currentVersion;
        private Integer submitCount;
    }

    @Data
    @Builder
    public static class AutosaveResponse {
        private Long archiveId;
        private Integer status;
        private String statusLabel;
        private String savedAt;
        private Integer currentVersion;
        private Integer submitCount;
    }

    @Data
    @Builder
    public static class VersionHistoryResponse {
        private Integer currentVersion;
        private List<VersionItemResponse> versions;
    }

    @Data
    @Builder
    public static class DuplicateCheckRequest {
        private String archiveType;
        private Map<String, Object> fields;
    }

    @Data
    @Builder
    public static class DuplicateCheckResponse {
        private boolean hasDuplicate;
        private List<SimilarItem> similarItems;
        private String suggestion;

        @Data
        @Builder
        public static class SimilarItem {
            private Long archiveId;
            private String title;
            private Integer status;
            private String statusLabel;
            private BigDecimal similarity;
        }
    }

    @Data
    @Builder
    public static class VersionItemResponse {
        private Integer version;
        private String title;
        private Integer status;
        private String statusLabel;
        private String rejectedReason;
        private String createdAt;
    }
}
