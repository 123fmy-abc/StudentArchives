package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent.*;
import com.example.studentarchives.entity.archive.*;
import com.example.studentarchives.entity.award.*;
import com.example.studentarchives.entity.grade.GpaRecord;
import com.example.studentarchives.entity.grade.SemesterGpaSummary;
import com.example.studentarchives.entity.org.Clazz;
import com.example.studentarchives.entity.org.College;
import com.example.studentarchives.entity.org.Major;
import com.example.studentarchives.entity.org.School;
import com.example.studentarchives.entity.org.Semester;
import com.example.studentarchives.entity.user.StudentProfile;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.enums.ArchiveTypeEnum;
import com.example.studentarchives.enums.AwardTypeEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 年度成长总结报告数据采集器
 * <p>
 * 负责：拉取学生年度操作记录 → 清洗过滤（无效状态/年份外/占位内容/重复/无关类型）→
 * 归类为荣誉、活动、志愿服务、实践、学习五个模块 → 生成结构化报告内容与快照哈希。
 * <p>
 * 数据口径：
 * <ul>
 *   <li>档案、奖项申报仅纳入审批状态为“已通过(2)”且未删除的记录，事件日期优先取获得/发生日期，
 *       缺失时回退到通过/提交/创建时间；</li>
 *   <li>课程成绩按学期归集（学期与目标年份有交集），同一课程多次修读取最高修读次数；</li>
 *   <li>重复数据按“模块 + 归一化标题 + 日期”去重，档案优先于奖项申报；</li>
 *   <li>月度分布与时间轴展示非课程类的成长事件，课程明细单列在 learning 中。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnualReportDataCollector {

    private static final DateTimeFormatter DATE_LABEL = DateTimeFormatter.ofPattern("yyyy.MM.dd");
    private static final DateTimeFormatter TIMELINE_LABEL = DateTimeFormatter.ofPattern("M月d日");
    private static final Pattern PLACEHOLDER_TITLE = Pattern.compile(
            "^(测试|test|demo|示例|样例|占位|占位符|placeholder|无|暂无|null|undefined|none|n/a|na|123+|abc+|asd+|aaa+|xxx+)"
                    + "([\\s_\\-]*\\d+)?$",
            Pattern.CASE_INSENSITIVE);
    /** 演示/种子数据标题前缀，仅用于展示时清理，不改变原始记录 */
    private static final Pattern SEED_TITLE_PREFIX = Pattern.compile("^[【\\[]\\s*种子\\s*[】\\]]\\s*");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private static final List<String> CATEGORY_ORDER = List.of("honor", "activity", "volunteer", "practice", "study");
    private static final Map<String, String> CATEGORY_NAMES = new LinkedHashMap<>();
    private static final Map<String, String> CATEGORY_EN = new LinkedHashMap<>();
    private static final Map<String, String> CATEGORY_TAGLINE = new LinkedHashMap<>();

    static {
        CATEGORY_NAMES.put("honor", "荣誉");
        CATEGORY_NAMES.put("activity", "活动");
        CATEGORY_NAMES.put("volunteer", "志愿服务");
        CATEGORY_NAMES.put("practice", "实践");
        CATEGORY_NAMES.put("study", "学习");

        CATEGORY_EN.put("honor", "HONOR");
        CATEGORY_EN.put("activity", "ACTIVITY");
        CATEGORY_EN.put("volunteer", "VOLUNTEER");
        CATEGORY_EN.put("practice", "PRACTICE");
        CATEGORY_EN.put("study", "LEARNING");

        CATEGORY_TAGLINE.put("honor", "每一份肯定，都是认真走过的证据");
        CATEGORY_TAGLINE.put("activity", "在人群与现场，找到自己的位置");
        CATEGORY_TAGLINE.put("volunteer", "把时间交给他人，也让善意留下刻度");
        CATEGORY_TAGLINE.put("practice", "走出课堂，在真实世界里试炼");
        CATEGORY_TAGLINE.put("study", "把知识读进心里，把成绩写进成长");
    }

    private final UserRepository userRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final ClazzRepository clazzRepository;
    private final MajorRepository majorRepository;
    private final CollegeRepository collegeRepository;
    private final SchoolRepository schoolRepository;
    private final SemesterRepository semesterRepository;
    private final ArchiveRepository archiveRepository;
    private final ArchiveCompetitionRepository archiveCompetitionRepository;
    private final ArchiveInnovationRepository archiveInnovationRepository;
    private final ArchiveResearchRepository archiveResearchRepository;
    private final ArchiveScholarshipRepository archiveScholarshipRepository;
    private final ArchiveCertificateRepository archiveCertificateRepository;
    private final ArchiveInternshipRepository archiveInternshipRepository;
    private final ArchiveOrganizationRepository archiveOrganizationRepository;
    private final ArchiveTrainingProjectRepository archiveTrainingProjectRepository;
    private final ArchiveSocialPracticeRepository archiveSocialPracticeRepository;
    private final ArchiveBookReviewRepository archiveBookReviewRepository;
    private final AwardApplicationRepository awardApplicationRepository;
    private final AwardCompetitionStarRepository awardCompetitionStarRepository;
    private final AwardInnovationStarRepository awardInnovationStarRepository;
    private final AwardResearchStarRepository awardResearchStarRepository;
    private final AwardResearchProjectRepository awardResearchProjectRepository;
    private final AwardSoftwareCopyrightRepository awardSoftwareCopyrightRepository;
    private final AwardPublishedPaperRepository awardPublishedPaperRepository;
    private final GpaRecordRepository gpaRecordRepository;
    private final SemesterGpaSummaryRepository semesterGpaSummaryRepository;
    private final ObjectMapper objectMapper;

    /** 采集结果：结构化报告内容（尚未填充叙事/Markdown）+ 数据快照哈希 */
    public record CollectResult(AnnualReportContent content, String snapshotHash) {
    }

    private record ArchiveCandidate(Archive archive, ArchiveTypeEnum type, LocalDate date) {
    }

    private record LearningResult(LearningSummary summary, int effectiveCourseCount, int courseRows,
                                  Map<Long, Semester> semesterMap) {
    }

    // ==================== 入口 ====================

    @Transactional(readOnly = true)
    public CollectResult collect(Long userId, int year) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "用户不存在"));
        StudentInfo student = buildStudentInfo(user);
        LocalDate yearStart = LocalDate.of(year, 1, 1);
        LocalDate yearEnd = LocalDate.of(year, 12, 31);

        DataQuality dq = DataQuality.builder()
                .scanned(0).valid(0).filtered(0)
                .invalidStatus(0).outOfYear(0).invalidContent(0)
                .duplicates(0).irrelevant(0)
                .notes(new ArrayList<>())
                .build();

        Map<String, List<Item>> itemsByCategory = new LinkedHashMap<>();
        for (String code : CATEGORY_ORDER) {
            itemsByCategory.put(code, new ArrayList<>());
        }
        Set<String> fingerprints = new HashSet<>();

        // 1. 档案记录
        collectArchives(userId, year, yearStart, yearEnd, dq, itemsByCategory, fingerprints);

        // 2. 奖项申报
        collectAwards(userId, year, yearStart, yearEnd, dq, itemsByCategory, fingerprints);

        // 3. 学习（课程成绩 + 学期汇总）
        LearningResult learning = collectLearning(userId, user.getSchoolId(), year, yearStart, yearEnd, dq);

        // 4. 各模块排序与统计
        BigDecimal volunteerHours = BigDecimal.ZERO;
        List<Item> allItems = new ArrayList<>();
        for (Map.Entry<String, List<Item>> entry : itemsByCategory.entrySet()) {
            List<Item> list = entry.getValue();
            list.sort(Comparator
                    .comparing(Item::getDate, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Item::getTitle, Comparator.nullsLast(String::compareTo)));
            allItems.addAll(list);
            if ("volunteer".equals(entry.getKey())) {
                for (Item item : list) {
                    if (item.getVolunteerHours() != null) {
                        volunteerHours = volunteerHours.add(item.getVolunteerHours());
                    }
                }
            }
        }

        // 5. 月度分布 / 分类占比 / 时间轴
        List<MonthlyStat> monthly = buildMonthlyDistribution(allItems, year);
        int activeMonths = (int) monthly.stream().filter(m -> m.getCount() > 0).count();
        List<Section> sections = buildSections(itemsByCategory, learning, volunteerHours, dq);
        List<CategoryStat> categoryDistribution = buildCategoryDistribution(sections);
        List<TimelineItem> timeline = buildTimeline(allItems, learning, year);

        // 6. 概览
        Overview overview = buildOverview(sections, learning, volunteerHours, activeMonths, allItems);

        int nonCourseValid = allItems.size();
        int valid = nonCourseValid + learning.effectiveCourseCount();
        dq.setValid(valid);
        dq.setFiltered(Math.max(0, dq.getScanned() - valid));
        dq.getNotes().add("仅纳入审批状态为“已通过”且未删除的档案与奖项申报记录。");
        dq.getNotes().add("课程成绩按学期归集，同一课程多次修读取最高修读次数；学期与 " + year + " 年有交集即纳入。");
        dq.getNotes().add("月度分布与时间轴展示非课程类成长事件，课程明细单列在“学习”模块的学业成绩单中。");
        if (valid == 0) {
            dq.getNotes().add("该年度暂无可用于生成报告的有效记录，报告以鼓励性文案呈现。");
        }

        AnnualReportContent content = AnnualReportContent.builder()
                .year(year)
                .reportTitle(year + " 年度成长总结报告")
                .student(student)
                .overview(overview)
                .sections(sections)
                .learning(learning.summary())
                .timeline(timeline)
                .monthlyDistribution(monthly)
                .categoryDistribution(categoryDistribution)
                .dataQuality(dq)
                .build();

        String hash = computeSnapshotHash(content);
        return new CollectResult(content, hash);
    }

    // ==================== 学生信息 ====================

    private StudentInfo buildStudentInfo(User user) {
        StudentProfile profile = studentProfileRepository.findByUserId(user.getId()).orElse(null);
        Clazz clazz = null;
        Major major = null;
        College college = null;
        if (profile != null && profile.getClassId() != null) {
            clazz = clazzRepository.findById(profile.getClassId()).orElse(null);
        }
        if (clazz != null && clazz.getMajorId() != null) {
            major = majorRepository.findById(clazz.getMajorId()).orElse(null);
        }
        if (major != null && major.getCollegeId() != null) {
            college = collegeRepository.findById(major.getCollegeId()).orElse(null);
        }
        School school = user.getSchoolId() == null ? null : schoolRepository.findById(user.getSchoolId()).orElse(null);
        return StudentInfo.builder()
                .name(user.getName())
                .userNo(user.getUserNo())
                .school(school != null ? school.getName() : null)
                .college(college != null ? college.getName() : null)
                .major(major != null ? major.getName() : null)
                .className(clazz != null ? clazz.getName() : null)
                .grade(clazz != null ? clazz.getGrade() : null)
                .degreeType(profile != null ? profile.getDegreeType() : null)
                .build();
    }

    // ==================== 档案记录 ====================

    private void collectArchives(Long userId, int year, LocalDate yearStart, LocalDate yearEnd, DataQuality dq,
                                 Map<String, List<Item>> itemsByCategory, Set<String> fingerprints) {
        List<Archive> archives = archiveRepository.findByUserId(userId);
        dq.setScanned(dq.getScanned() + archives.size());

        List<ArchiveCandidate> candidates = new ArrayList<>();
        for (Archive archive : archives) {
            if (!Integer.valueOf(2).equals(archive.getStatus())) {
                dq.setInvalidStatus(dq.getInvalidStatus() + 1);
                continue;
            }
            LocalDate date = archiveEventDate(archive);
            if (date == null || date.isBefore(yearStart) || date.isAfter(yearEnd)) {
                dq.setOutOfYear(dq.getOutOfYear() + 1);
                continue;
            }
            if (!isValidTitle(archive.getTitle())) {
                dq.setInvalidContent(dq.getInvalidContent() + 1);
                continue;
            }
            ArchiveTypeEnum type = ArchiveTypeEnum.of(ArchiveTypeEnum.normalizeAlias(archive.getArchiveType()));
            if (type == null) {
                dq.setIrrelevant(dq.getIrrelevant() + 1);
                continue;
            }
            candidates.add(new ArchiveCandidate(archive, type, date));
        }
        if (candidates.isEmpty()) {
            return;
        }

        List<Long> ids = candidates.stream().map(c -> c.archive().getId()).collect(Collectors.toList());
        Map<Long, ArchiveCompetition> competitions = toMap(archiveCompetitionRepository.findByArchiveIdIn(ids),
                ArchiveCompetition::getArchiveId);
        Map<Long, ArchiveInnovation> innovations = toMap(archiveInnovationRepository.findByArchiveIdIn(ids),
                ArchiveInnovation::getArchiveId);
        Map<Long, ArchiveResearch> researches = toMap(archiveResearchRepository.findByArchiveIdIn(ids),
                ArchiveResearch::getArchiveId);
        Map<Long, ArchiveScholarship> scholarships = toMap(archiveScholarshipRepository.findByArchiveIdIn(ids),
                ArchiveScholarship::getArchiveId);
        Map<Long, ArchiveCertificate> certificates = toMap(archiveCertificateRepository.findByArchiveIdIn(ids),
                ArchiveCertificate::getArchiveId);
        Map<Long, ArchiveInternship> internships = toMap(archiveInternshipRepository.findByArchiveIdIn(ids),
                ArchiveInternship::getArchiveId);
        Map<Long, ArchiveOrganization> organizations = toMap(archiveOrganizationRepository.findByArchiveIdIn(ids),
                ArchiveOrganization::getArchiveId);
        Map<Long, ArchiveTrainingProject> trainings = toMap(archiveTrainingProjectRepository.findByArchiveIdIn(ids),
                ArchiveTrainingProject::getArchiveId);
        Map<Long, ArchiveSocialPractice> practices = toMap(archiveSocialPracticeRepository.findByArchiveIdIn(ids),
                ArchiveSocialPractice::getArchiveId);
        Map<Long, ArchiveBookReview> bookReviews = toMap(archiveBookReviewRepository.findByArchiveIdIn(ids),
                ArchiveBookReview::getArchiveId);

        for (ArchiveCandidate candidate : candidates) {
            Archive a = candidate.archive();
            Long id = a.getId();
            Item item = switch (candidate.type()) {
                case ACADEMIC_COMPETITION -> buildCompetitionItem(a, candidate.date(), competitions.get(id));
                case INNOVATION_ENTREPRENEURSHIP -> buildInnovationItem(a, candidate.date(), innovations.get(id));
                case ACADEMIC_RESEARCH -> buildResearchItem(a, candidate.date(), researches.get(id));
                case SCHOLARSHIP -> buildScholarshipItem(a, candidate.date(), scholarships.get(id));
                case HONOR_CERTIFICATE -> buildCertificateItem(a, candidate.date(), certificates.get(id));
                case INTERNSHIP -> buildInternshipItem(a, candidate.date(), internships.get(id));
                case ORGANIZATION -> buildOrganizationItem(a, candidate.date(), organizations.get(id));
                case TRAINING_PROJECT -> buildTrainingItem(a, candidate.date(), trainings.get(id));
                case SOCIAL_PRACTICE -> buildSocialPracticeItem(a, candidate.date(), practices.get(id));
                case BOOK_REVIEW -> buildBookReviewItem(a, candidate.date(), bookReviews.get(id));
            };
            addItem(item, dq, itemsByCategory, fingerprints);
        }
    }

    private Item buildCompetitionItem(Archive a, LocalDate date, ArchiveCompetition ext) {
        String compType = ext != null ? trimToNull(ext.getCompetitionType()) : null;
        String awardLevel = ext != null ? trimToNull(ext.getAwardLevel()) : null;
        String role = ext != null ? trimToNull(ext.getParticipantRole()) : null;
        String compName = ext != null ? trimToNull(ext.getCompetitionName()) : null;
        List<String> tags = tags(compType, awardLevel, role);
        String subtitle = joinNonBlank(" · ", compType, compName != null && !compName.equals(a.getTitle()) ? compName : null, role);
        return baseItem("archive", a.getId(), "honor", "学科竞赛", a.getTitle(), date)
                .subtitle(subtitle)
                .metric(awardLevel)
                .tags(tags)
                .role(role)
                .highlight(true)
                .build();
    }

    private Item buildInnovationItem(Archive a, LocalDate date, ArchiveInnovation ext) {
        String company = ext != null ? trimToNull(ext.getCompanyName()) : null;
        String industry = ext != null ? trimToNull(ext.getIndustryType()) : null;
        String projectType = ext != null ? trimToNull(ext.getProjectType()) : null;
        String role = ext != null ? trimToNull(ext.getParticipantRole()) : null;
        return baseItem("archive", a.getId(), "practice", "创新创业", a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", company, industry, projectType, role))
                .metric(role)
                .tags(tags(industry, projectType, role))
                .role(role)
                .organization(company)
                .build();
    }

    private Item buildResearchItem(Archive a, LocalDate date, ArchiveResearch ext) {
        String level = ext != null ? trimToNull(ext.getProjectLevel()) : null;
        String type = ext != null ? trimToNull(ext.getProjectType()) : null;
        String role = ext != null ? trimToNull(ext.getParticipantRole()) : null;
        String period = ext == null ? null : period(ext.getStartDate(), ext.getEndDate());
        return baseItem("archive", a.getId(), "study", "学术研究", a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", level, type, role))
                .period(period)
                .metric(level)
                .tags(tags(level, type, role))
                .role(role)
                .build();
    }

    private Item buildScholarshipItem(Archive a, LocalDate date, ArchiveScholarship ext) {
        String category = ext != null ? trimToNull(ext.getScholarshipCategory()) : null;
        String level = ext != null ? trimToNull(ext.getAwardLevel()) : null;
        return baseItem("archive", a.getId(), "honor", "奖学金", a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", category, level))
                .metric(level)
                .tags(tags(category, level))
                .highlight(true)
                .build();
    }

    private Item buildCertificateItem(Archive a, LocalDate date, ArchiveCertificate ext) {
        String certType = ext != null ? trimToNull(ext.getCertificateType()) : null;
        String issuer = ext != null ? trimToNull(ext.getIssuingUnit()) : null;
        String certNo = ext != null ? trimToNull(ext.getCertificateNo()) : null;
        return baseItem("archive", a.getId(), "honor", "荣誉证书", a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", certType, issuer))
                .description(certNo == null ? null : "证书编号：" + certNo)
                .tags(tags(certType, issuer))
                .organization(issuer)
                .highlight(true)
                .build();
    }

    private Item buildInternshipItem(Archive a, LocalDate date, ArchiveInternship ext) {
        String company = ext != null ? trimToNull(ext.getCompanyName()) : null;
        String position = ext != null ? trimToNull(ext.getPosition()) : null;
        String location = ext != null ? trimToNull(ext.getLocation()) : null;
        String period = ext == null ? null : period(ext.getStartDate(), ext.getEndDate());
        return baseItem("archive", a.getId(), "practice", "实习经历", a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", company, position, location))
                .period(period)
                .metric(position)
                .tags(tags(position, location))
                .role(position)
                .organization(company)
                .location(location)
                .build();
    }

    private Item buildOrganizationItem(Archive a, LocalDate date, ArchiveOrganization ext) {
        String department = ext != null ? trimToNull(ext.getDepartment()) : null;
        String position = ext != null ? trimToNull(ext.getPositionTitle()) : null;
        String level = ext != null ? trimToNull(ext.getOrgLevel()) : null;
        String period = ext == null ? null : period(ext.getStartDate(), ext.getEndDate());
        return baseItem("archive", a.getId(), "activity", "组织履历", a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", department, position, level))
                .period(period)
                .metric(position)
                .tags(tags(department, position, level))
                .role(position)
                .organization(department)
                .build();
    }

    private Item buildTrainingItem(Archive a, LocalDate date, ArchiveTrainingProject ext) {
        String content = ext != null ? trimToNull(ext.getProjectContent()) : null;
        String period = ext == null ? null : period(ext.getStartDate(), ext.getEndDate());
        return baseItem("archive", a.getId(), "study", "实训项目", a.getTitle(), date)
                .subtitle("实训项目")
                .description(truncate(content, 180))
                .period(period)
                .tags(tags("实训项目"))
                .build();
    }

    private Item buildSocialPracticeItem(Archive a, LocalDate date, ArchiveSocialPractice ext) {
        String unit = ext != null ? trimToNull(ext.getPracticeUnit()) : null;
        String location = ext != null ? trimToNull(ext.getPracticeLocation()) : null;
        String role = ext != null ? trimToNull(ext.getParticipantRole()) : null;
        String activityName = ext != null ? trimToNull(ext.getActivityName()) : null;
        BigDecimal hours = ext != null && ext.getVolunteerHours() != null ? ext.getVolunteerHours() : BigDecimal.ZERO;
        String period = ext == null ? null : period(ext.getStartDate(), ext.getEndDate());
        boolean volunteer = hours.compareTo(BigDecimal.ZERO) > 0
                || isVolunteerText(a.getTitle()) || isVolunteerText(activityName);
        String category = volunteer ? "volunteer" : "activity";
        String typeLabel = volunteer ? "志愿服务" : "社会实践";
        String metric = hours.compareTo(BigDecimal.ZERO) > 0 ? "志愿时长 " + plain(hours) + " 小时" : null;
        return baseItem("archive", a.getId(), category, typeLabel, a.getTitle(), date)
                .subtitle(joinNonBlank(" · ", unit, location, role))
                .period(period)
                .metric(metric)
                .volunteerHours(volunteer && hours.compareTo(BigDecimal.ZERO) > 0 ? hours : null)
                .tags(tags(typeLabel, role, location))
                .role(role)
                .organization(unit)
                .location(location)
                .build();
    }

    private Item buildBookReviewItem(Archive a, LocalDate date, ArchiveBookReview ext) {
        String bookName = ext != null ? trimToNull(ext.getBookName()) : null;
        String content = ext != null ? trimToNull(ext.getReviewContent()) : null;
        return baseItem("archive", a.getId(), "study", "图书心得", bookName != null ? bookName : a.getTitle(), date)
                .subtitle("阅读心得")
                .description(truncate(content, 180))
                .tags(tags("阅读", "图书心得"))
                .build();
    }

    private LocalDate archiveEventDate(Archive archive) {
        if (archive.getObtainedAt() != null) {
            return archive.getObtainedAt();
        }
        LocalDateTime t = null;
        if (archive.getAuditInfo() != null) {
            t = firstNonNull(archive.getAuditInfo().getPassedAt(), archive.getAuditInfo().getSubmittedAt(),
                    archive.getAuditInfo().getAuditedAt());
        }
        if (t == null) {
            t = archive.getCreatedAt();
        }
        return t == null ? null : t.toLocalDate();
    }

    // ==================== 奖项申报 ====================

    private void collectAwards(Long userId, int year, LocalDate yearStart, LocalDate yearEnd, DataQuality dq,
                               Map<String, List<Item>> itemsByCategory, Set<String> fingerprints) {
        List<AwardApplication> awards = awardApplicationRepository.findByUserId(userId);
        dq.setScanned(dq.getScanned() + awards.size());

        List<AwardApplication> candidates = new ArrayList<>();
        for (AwardApplication app : awards) {
            if (!Integer.valueOf(2).equals(app.getStatus())) {
                dq.setInvalidStatus(dq.getInvalidStatus() + 1);
                continue;
            }
            if (!isValidTitle(app.getTitle())) {
                dq.setInvalidContent(dq.getInvalidContent() + 1);
                continue;
            }
            candidates.add(app);
        }
        if (candidates.isEmpty()) {
            return;
        }

        List<Long> ids = candidates.stream().map(AwardApplication::getId).collect(Collectors.toList());
        Map<Long, AwardCompetitionStar> competitionStars = toMap(
                awardCompetitionStarRepository.findByApplicationIdIn(ids), AwardCompetitionStar::getApplicationId);
        Map<Long, AwardInnovationStar> innovationStars = toMap(
                awardInnovationStarRepository.findByApplicationIdIn(ids), AwardInnovationStar::getApplicationId);
        Map<Long, AwardResearchStar> researchStars = toMap(
                awardResearchStarRepository.findByApplicationIdIn(ids), AwardResearchStar::getApplicationId);

        Map<Long, List<AwardResearchProject>> researchProjects = Collections.emptyMap();
        Map<Long, List<AwardSoftwareCopyright>> softwareCopyrights = Collections.emptyMap();
        Map<Long, List<AwardPublishedPaper>> publishedPapers = Collections.emptyMap();
        if (!researchStars.isEmpty()) {
            List<Long> starIds = researchStars.values().stream().map(AwardResearchStar::getId).collect(Collectors.toList());
            researchProjects = awardResearchProjectRepository.findByResearchStarIdIn(starIds).stream()
                    .collect(Collectors.groupingBy(AwardResearchProject::getResearchStarId));
            softwareCopyrights = awardSoftwareCopyrightRepository.findByResearchStarIdIn(starIds).stream()
                    .collect(Collectors.groupingBy(AwardSoftwareCopyright::getResearchStarId));
            publishedPapers = awardPublishedPaperRepository.findByResearchStarIdIn(starIds).stream()
                    .collect(Collectors.groupingBy(AwardPublishedPaper::getResearchStarId));
        }

        for (AwardApplication app : candidates) {
            AwardTypeEnum type = AwardTypeEnum.of(app.getAwardType());
            List<Item> items;
            if (type == AwardTypeEnum.COMPETITION_STAR) {
                items = List.of(buildCompetitionStarItem(app, competitionStars.get(app.getId())));
            } else if (type == AwardTypeEnum.INNOVATION_STAR) {
                items = List.of(buildInnovationStarItem(app, innovationStars.get(app.getId())));
            } else if (type == AwardTypeEnum.RESEARCH_STAR) {
                AwardResearchStar star = researchStars.get(app.getId());
                items = buildResearchStarItems(app, star, researchProjects, softwareCopyrights, publishedPapers);
            } else {
                items = List.of(buildGenericAwardItem(app));
            }
            for (Item item : items) {
                LocalDate date = parseDate(item.getDate());
                if (date == null || date.isBefore(yearStart) || date.isAfter(yearEnd)) {
                    dq.setOutOfYear(dq.getOutOfYear() + 1);
                    continue;
                }
                addItem(item, dq, itemsByCategory, fingerprints);
            }
        }
    }

    private Item buildCompetitionStarItem(AwardApplication app, AwardCompetitionStar ext) {
        LocalDate date = ext != null && ext.getParticipatedAt() != null
                ? ext.getParticipatedAt() : auditDate(app);
        String level = ext != null ? trimToNull(ext.getCompetitionLevel()) : null;
        String awardLevel = ext != null ? trimToNull(ext.getAwardLevel()) : null;
        String compName = ext != null ? trimToNull(ext.getCompetitionName()) : null;
        return baseItem("award", app.getId(), "honor", "竞赛之星", app.getTitle(), date)
                .subtitle(joinNonBlank(" · ", compName, level, awardLevel, trimToNull(app.getIssuingUnit())))
                .metric(awardLevel != null ? awardLevel : "竞赛之星")
                .tags(tags("竞赛之星", compName, level, awardLevel))
                .role(trimToNull(app.getParticipantRole()))
                .organization(trimToNull(app.getIssuingUnit()))
                .highlight(true)
                .build();
    }

    private Item buildInnovationStarItem(AwardApplication app, AwardInnovationStar ext) {
        LocalDate date = ext != null && ext.getRegisteredAt() != null
                ? ext.getRegisteredAt() : auditDate(app);
        String company = ext != null ? trimToNull(ext.getCompanyName()) : null;
        String industry = ext != null ? trimToNull(ext.getIndustryType()) : null;
        String rank = ext != null ? trimToNull(ext.getApplicantRank()) : trimToNull(app.getParticipantRole());
        return baseItem("award", app.getId(), "honor", "双创之星", app.getTitle(), date)
                .subtitle(joinNonBlank(" · ", company, industry, rank, trimToNull(app.getIssuingUnit())))
                .metric("双创之星")
                .tags(tags("双创之星", industry, rank))
                .role(rank)
                .organization(company)
                .highlight(true)
                .build();
    }

    private List<Item> buildResearchStarItems(AwardApplication app, AwardResearchStar star,
                                              Map<Long, List<AwardResearchProject>> projects,
                                              Map<Long, List<AwardSoftwareCopyright>> copyrights,
                                              Map<Long, List<AwardPublishedPaper>> papers) {
        List<Item> items = new ArrayList<>();
        if (star != null) {
            Long starId = star.getId();
            String category = trimToNull(star.getPrimaryCategory());
            for (AwardResearchProject p : projects.getOrDefault(starId, List.of())) {
                LocalDate date = p.getEstablishedAt() != null ? p.getEstablishedAt() : auditDate(app);
                items.add(baseItem("award", app.getId(), "honor", "科研之星", p.getProjectName(), date)
                        .idSuffix("project-" + p.getId())
                        .subtitle(joinNonBlank(" · ", "科研项目", trimToNull(p.getProjectLevel()), trimToNull(p.getRankTotal())))
                        .metric(trimToNull(p.getProjectLevel()))
                        .tags(tags("科研之星", "科研项目", category, p.getProjectLevel()))
                        .role(trimToNull(app.getParticipantRole()))
                        .organization(trimToNull(app.getIssuingUnit()))
                        .highlight(true)
                        .build());
            }
            for (AwardPublishedPaper p : papers.getOrDefault(starId, List.of())) {
                LocalDate date = p.getPublishedAt() != null ? p.getPublishedAt() : auditDate(app);
                items.add(baseItem("award", app.getId(), "honor", "科研之星", p.getPaperTitle(), date)
                        .idSuffix("paper-" + p.getId())
                        .subtitle(joinNonBlank(" · ", "发表论文", trimToNull(p.getJournalName()), trimToNull(p.getRankTotal())))
                        .metric("发表论文")
                        .tags(tags("科研之星", "发表论文", p.getJournalName()))
                        .role(trimToNull(app.getParticipantRole()))
                        .highlight(true)
                        .build());
            }
            for (AwardSoftwareCopyright c : copyrights.getOrDefault(starId, List.of())) {
                LocalDate date = c.getApprovedAt() != null ? c.getApprovedAt() : auditDate(app);
                items.add(baseItem("award", app.getId(), "honor", "科研之星", c.getSoftwareName(), date)
                        .idSuffix("copyright-" + c.getId())
                        .subtitle(joinNonBlank(" · ", "软件著作权", trimToNull(c.getRankTotal())))
                        .metric("软件著作权")
                        .tags(tags("科研之星", "软件著作权"))
                        .role(trimToNull(app.getParticipantRole()))
                        .highlight(true)
                        .build());
            }
        }
        if (items.isEmpty()) {
            items.add(baseItem("award", app.getId(), "honor", "科研之星", app.getTitle(), auditDate(app))
                    .subtitle(joinNonBlank(" · ", "科研之星", trimToNull(app.getIssuingUnit())))
                    .metric("科研之星")
                    .tags(tags("科研之星"))
                    .role(trimToNull(app.getParticipantRole()))
                    .organization(trimToNull(app.getIssuingUnit()))
                    .highlight(true)
                    .build());
        }
        return items;
    }

    private Item buildGenericAwardItem(AwardApplication app) {
        String typeLabel = AwardTypeEnum.of(app.getAwardType()) != null
                ? AwardTypeEnum.of(app.getAwardType()).getLabel() : "奖项申报";
        return baseItem("award", app.getId(), "honor", typeLabel, app.getTitle(), auditDate(app))
                .subtitle(joinNonBlank(" · ", typeLabel, trimToNull(app.getIssuingUnit())))
                .metric(typeLabel)
                .tags(tags(typeLabel))
                .role(trimToNull(app.getParticipantRole()))
                .organization(trimToNull(app.getIssuingUnit()))
                .highlight(true)
                .build();
    }

    private LocalDate auditDate(AwardApplication app) {
        LocalDateTime t = null;
        if (app.getAuditInfo() != null) {
            t = firstNonNull(app.getAuditInfo().getPassedAt(), app.getAuditInfo().getSubmittedAt(),
                    app.getAuditInfo().getAuditedAt());
        }
        if (t == null) {
            t = app.getCreatedAt();
        }
        return t == null ? null : t.toLocalDate();
    }

    // ==================== 学习 / 成绩 ====================

    private LearningResult collectLearning(Long userId, Long schoolId, int year, LocalDate yearStart, LocalDate yearEnd,
                                           DataQuality dq) {
        List<Semester> allSemesters = schoolId != null
                ? semesterRepository.findBySchoolId(schoolId) : semesterRepository.findAll();
        Map<Long, Semester> semesterMap = allSemesters.stream()
                .collect(Collectors.toMap(Semester::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        List<GpaRecord> rawRecords = gpaRecordRepository.findActiveByUserId(userId);
        Map<String, GpaRecord> bestByCourse = new LinkedHashMap<>();
        int inScopeRows = 0;
        for (GpaRecord record : rawRecords) {
            Semester semester = record.getSemesterId() == null ? null : semesterMap.get(record.getSemesterId());
            boolean inYear = semester != null
                    ? semesterOverlaps(semester, yearStart, yearEnd)
                    : (record.getCreatedAt() != null && record.getCreatedAt().getYear() == year);
            if (!inYear) {
                continue;
            }
            inScopeRows++;
            dq.setScanned(dq.getScanned() + 1);
            if (!hasText(record.getCourseName()) || (record.getScore() == null && record.getGpa() == null)) {
                dq.setInvalidContent(dq.getInvalidContent() + 1);
                continue;
            }
            String key = (record.getSemesterId() == null ? "none" : record.getSemesterId()) + "|"
                    + normalizeKey(hasText(record.getCourseCode()) ? record.getCourseCode() : record.getCourseName());
            GpaRecord existing = bestByCourse.get(key);
            if (existing == null) {
                bestByCourse.put(key, record);
            } else {
                dq.setDuplicates(dq.getDuplicates() + 1);
                int newAttempt = record.getAttemptNo() == null ? 0 : record.getAttemptNo();
                int oldAttempt = existing.getAttemptNo() == null ? 0 : existing.getAttemptNo();
                if (newAttempt > oldAttempt || (newAttempt == oldAttempt
                        && (record.getId() != null && existing.getId() != null && record.getId() > existing.getId()))) {
                    bestByCourse.put(key, record);
                }
            }
        }

        List<CourseItem> courses = new ArrayList<>();
        for (GpaRecord record : bestByCourse.values()) {
            Semester semester = record.getSemesterId() == null ? null : semesterMap.get(record.getSemesterId());
            LocalDate courseDate = semester == null
                    ? (record.getCreatedAt() != null ? record.getCreatedAt().toLocalDate() : yearStart)
                    : clampSemesterDate(semester, yearStart, yearEnd);
            courses.add(CourseItem.builder()
                    .courseName(record.getCourseName().trim())
                    .courseCode(trimToNull(record.getCourseCode()))
                    .courseType(trimToNull(record.getCourseType()))
                    .credit(record.getCredit())
                    .score(record.getScore())
                    .gpa(record.getGpa())
                    .semesterName(semester != null ? semester.getName() : "未归集学期")
                    .date(courseDate.format(DATE_LABEL))
                    .build());
        }
        courses.sort(Comparator
                .comparing(CourseItem::getDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(CourseItem::getScore, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(CourseItem::getCourseName, Comparator.nullsLast(String::compareTo)));

        // 学期汇总
        List<SemesterGpaSummary> summariesRaw = semesterGpaSummaryRepository.findByUserId(userId);
        Map<Long, SemesterGpaSummary> summaryBySemester = new LinkedHashMap<>();
        for (SemesterGpaSummary s : summariesRaw) {
            Semester semester = s.getSemesterId() == null ? null : semesterMap.get(s.getSemesterId());
            if (semester == null || !semesterOverlaps(semester, yearStart, yearEnd)) {
                continue;
            }
            SemesterGpaSummary existing = summaryBySemester.get(s.getSemesterId());
            if (existing == null || (s.getId() != null && existing.getId() != null && s.getId() > existing.getId())) {
                summaryBySemester.put(s.getSemesterId(), s);
            }
        }
        List<SemesterSummary> semesters = new ArrayList<>();
        for (SemesterGpaSummary s : summaryBySemester.values()) {
            Semester semester = semesterMap.get(s.getSemesterId());
            semesters.add(SemesterSummary.builder()
                    .semesterName(semester != null ? semester.getName() : "未归集学期")
                    .startDate(semester != null && semester.getStartDate() != null ? semester.getStartDate().toString() : null)
                    .endDate(semester != null && semester.getEndDate() != null ? semester.getEndDate().toString() : null)
                    .courseCount(s.getCourseCount())
                    .totalCredit(s.getTotalCredit())
                    .weightedGpa(s.getWeightedGpa())
                    .averageScore(s.getAverageScore())
                    .rankInClass(s.getRankInClass())
                    .rankInMajor(s.getRankInMajor())
                    .build());
        }
        semesters.sort(Comparator.comparing(SemesterSummary::getStartDate,
                Comparator.nullsLast(Comparator.reverseOrder())));

        // 计算学习指标
        BigDecimal totalCredits = BigDecimal.ZERO;
        BigDecimal scoreWeighted = BigDecimal.ZERO;
        BigDecimal scoreWeight = BigDecimal.ZERO;
        BigDecimal gpaWeighted = BigDecimal.ZERO;
        BigDecimal gpaWeight = BigDecimal.ZERO;
        for (CourseItem c : courses) {
            BigDecimal credit = c.getCredit() == null ? BigDecimal.ZERO : c.getCredit();
            totalCredits = totalCredits.add(credit);
            BigDecimal weight = credit.compareTo(BigDecimal.ZERO) > 0 ? credit : BigDecimal.ONE;
            if (c.getScore() != null) {
                scoreWeighted = scoreWeighted.add(c.getScore().multiply(weight));
                scoreWeight = scoreWeight.add(weight);
            }
            if (c.getGpa() != null) {
                gpaWeighted = gpaWeighted.add(c.getGpa().multiply(weight));
                gpaWeight = gpaWeight.add(weight);
            }
        }
        BigDecimal averageScore = scoreWeight.compareTo(BigDecimal.ZERO) > 0
                ? scoreWeighted.divide(scoreWeight, 2, RoundingMode.HALF_UP) : null;
        BigDecimal weightedGpa = gpaWeight.compareTo(BigDecimal.ZERO) > 0
                ? gpaWeighted.divide(gpaWeight, 2, RoundingMode.HALF_UP) : null;
        int totalCourses = courses.size();

        // 无课程明细时回退到学期汇总
        if (courses.isEmpty() && !semesters.isEmpty()) {
            BigDecimal sumCredit = BigDecimal.ZERO;
            BigDecimal sumGpa = BigDecimal.ZERO;
            BigDecimal gpaCredit = BigDecimal.ZERO;
            BigDecimal sumScore = BigDecimal.ZERO;
            BigDecimal scoreCredit = BigDecimal.ZERO;
            int count = 0;
            for (SemesterSummary s : semesters) {
                BigDecimal credit = s.getTotalCredit() == null ? BigDecimal.ZERO : s.getTotalCredit();
                sumCredit = sumCredit.add(credit);
                BigDecimal weight = credit.compareTo(BigDecimal.ZERO) > 0 ? credit : BigDecimal.ONE;
                if (s.getWeightedGpa() != null) {
                    sumGpa = sumGpa.add(s.getWeightedGpa().multiply(weight));
                    gpaCredit = gpaCredit.add(weight);
                }
                if (s.getAverageScore() != null) {
                    sumScore = sumScore.add(s.getAverageScore().multiply(weight));
                    scoreCredit = scoreCredit.add(weight);
                }
                if (s.getCourseCount() != null) {
                    count += s.getCourseCount();
                }
            }
            totalCredits = sumCredit;
            totalCourses = count;
            weightedGpa = gpaCredit.compareTo(BigDecimal.ZERO) > 0
                    ? sumGpa.divide(gpaCredit, 2, RoundingMode.HALF_UP) : null;
            averageScore = scoreCredit.compareTo(BigDecimal.ZERO) > 0
                    ? sumScore.divide(scoreCredit, 2, RoundingMode.HALF_UP) : null;
        }

        Integer rankInClass = null;
        Integer rankInMajor = null;
        String latestSemester = null;
        for (SemesterSummary s : semesters) {
            if (latestSemester == null) {
                latestSemester = s.getSemesterName();
            }
            if (rankInClass == null && s.getRankInClass() != null) {
                rankInClass = s.getRankInClass();
            }
            if (rankInMajor == null && s.getRankInMajor() != null) {
                rankInMajor = s.getRankInMajor();
            }
        }
        if (latestSemester == null && !courses.isEmpty()) {
            latestSemester = courses.get(0).getSemesterName();
        }

        LearningSummary summary = LearningSummary.builder()
                .totalCourses(totalCourses)
                .totalCredits(scale2(totalCredits))
                .averageScore(averageScore)
                .weightedGpa(weightedGpa)
                .rankInClass(rankInClass)
                .rankInMajor(rankInMajor)
                .latestSemester(latestSemester)
                .courses(courses)
                .semesters(semesters)
                .build();
        return new LearningResult(summary, totalCourses, inScopeRows, semesterMap);
    }

    // ==================== 模块 / 概览 / 分布 ====================

    private void addItem(Item item, DataQuality dq, Map<String, List<Item>> itemsByCategory, Set<String> fingerprints) {
        if (item == null || !hasText(item.getTitle()) || !hasText(item.getCategory())) {
            dq.setInvalidContent(dq.getInvalidContent() + 1);
            return;
        }
        String fingerprint = item.getCategory() + "|" + normalizeKey(item.getTitle()) + "|"
                + (item.getDate() == null ? "" : item.getDate());
        if (!fingerprints.add(fingerprint)) {
            dq.setDuplicates(dq.getDuplicates() + 1);
            return;
        }
        itemsByCategory.computeIfAbsent(item.getCategory(), k -> new ArrayList<>()).add(item);
    }

    private List<Section> buildSections(Map<String, List<Item>> itemsByCategory, LearningResult learning,
                                        BigDecimal volunteerHours, DataQuality dq) {
        List<Section> sections = new ArrayList<>();
        for (String code : CATEGORY_ORDER) {
            List<Item> items = itemsByCategory.getOrDefault(code, List.of());
            int count = items.size() + ("study".equals(code) ? learning.effectiveCourseCount() : 0);
            String summary;
            if ("study".equals(code)) {
                summary = buildStudySummary(items.size(), learning, count);
            } else if ("volunteer".equals(code)) {
                summary = count == 0 ? "本年度暂无志愿服务记录。"
                        : "本年度共记录 " + count + " 项志愿服务，累计志愿时长 " + plain(volunteerHours) + " 小时。";
            } else {
                summary = count == 0 ? "本年度暂无" + CATEGORY_NAMES.get(code) + "记录。"
                        : "本年度共记录 " + count + " 项" + CATEGORY_NAMES.get(code) + "，"
                        + summarizeItems(items);
            }
            sections.add(Section.builder()
                    .code(code)
                    .name(CATEGORY_NAMES.get(code))
                    .englishName(CATEGORY_EN.get(code))
                    .tagline(CATEGORY_TAGLINE.get(code))
                    .count(count)
                    .summary(summary)
                    .items(new ArrayList<>(items))
                    .build());
        }
        return sections;
    }

    private String buildStudySummary(int studyItems, LearningResult learning, int count) {
        LearningSummary s = learning.summary();
        if (count == 0) {
            return "本年度暂无学习类记录。";
        }
        List<String> parts = new ArrayList<>();
        if (learning.effectiveCourseCount() > 0) {
            parts.add("修读 " + learning.effectiveCourseCount() + " 门课程");
        }
        if (s.getWeightedGpa() != null) {
            parts.add("加权绩点 " + plain(s.getWeightedGpa()));
        }
        if (s.getAverageScore() != null) {
            parts.add("平均分 " + plain(s.getAverageScore()));
        }
        if (s.getTotalCredits() != null && s.getTotalCredits().compareTo(BigDecimal.ZERO) > 0) {
            parts.add("总学分 " + plain(s.getTotalCredits()));
        }
        if (studyItems > 0) {
            parts.add("另有 " + studyItems + " 项研究/实训/阅读记录");
        }
        return parts.isEmpty() ? "本年度共记录 " + count + " 项学习成长。" : String.join("，", parts) + "。";
    }

    private String summarizeItems(List<Item> items) {
        if (items.isEmpty()) {
            return "";
        }
        List<String> titles = items.stream().limit(2).map(Item::getTitle).collect(Collectors.toList());
        return "包括「" + String.join("」「", titles) + "」" + (items.size() > 2 ? "等" : "") + "。";
    }

    private List<CategoryStat> buildCategoryDistribution(List<Section> sections) {
        int total = sections.stream().mapToInt(s -> s.getCount() == null ? 0 : s.getCount()).sum();
        List<CategoryStat> list = new ArrayList<>();
        for (Section s : sections) {
            BigDecimal pct = total == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(s.getCount() * 100.0 / total).setScale(1, RoundingMode.HALF_UP);
            list.add(CategoryStat.builder()
                    .code(s.getCode()).name(s.getName()).count(s.getCount()).percentage(pct).build());
        }
        return list;
    }

    private List<MonthlyStat> buildMonthlyDistribution(List<Item> allItems, int year) {
        int[] counts = new int[12];
        for (Item item : allItems) {
            LocalDate d = parseDate(item.getDate());
            if (d != null && d.getYear() == year) {
                counts[d.getMonthValue() - 1]++;
            }
        }
        List<MonthlyStat> list = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            list.add(MonthlyStat.builder().month(i + 1).label((i + 1) + "月").count(counts[i]).build());
        }
        return list;
    }

    private List<TimelineItem> buildTimeline(List<Item> allItems, LearningResult learning, int year) {
        List<TimelineItem> timeline = new ArrayList<>();
        for (Item item : allItems) {
            LocalDate date = parseDate(item.getDate());
            timeline.add(TimelineItem.builder()
                    .date(item.getDate())
                    .dateLabel(date == null ? "" : date.format(TIMELINE_LABEL))
                    .category(item.getCategory())
                    .categoryName(CATEGORY_NAMES.getOrDefault(item.getCategory(), item.getCategory()))
                    .title(item.getTitle())
                    .subtitle(item.getSubtitle())
                    .metric(item.getMetric())
                    .sourceType(item.getSourceType())
                    .build());
        }
        // 学期学业小结纳入时间轴
        for (SemesterSummary s : learning.summary().getSemesters()) {
            LocalDate end = parseDate(s.getEndDate());
            LocalDate start = parseDate(s.getStartDate());
            LocalDate date = end != null ? end : start;
            if (date == null || date.getYear() != year) {
                if (start != null && start.getYear() == year) {
                    date = start;
                } else {
                    continue;
                }
            }
            List<String> parts = new ArrayList<>();
            if (s.getCourseCount() != null) {
                parts.add("修读 " + s.getCourseCount() + " 门课程");
            }
            if (s.getWeightedGpa() != null) {
                parts.add("加权绩点 " + plain(s.getWeightedGpa()));
            }
            if (s.getAverageScore() != null) {
                parts.add("平均分 " + plain(s.getAverageScore()));
            }
            String metric = s.getRankInClass() != null ? "班级排名第 " + s.getRankInClass() + " 名" : null;
            timeline.add(TimelineItem.builder()
                    .date(date.toString())
                    .dateLabel(date.format(TIMELINE_LABEL))
                    .category("study")
                    .categoryName("学习")
                    .title(s.getSemesterName() + " 学业小结")
                    .subtitle(String.join(" · ", parts))
                    .metric(metric)
                    .sourceType("gpa_summary")
                    .build());
        }
        timeline.sort(Comparator.comparing(TimelineItem::getDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(TimelineItem::getTitle, Comparator.nullsLast(String::compareTo)));
        return timeline.size() > 80 ? new ArrayList<>(timeline.subList(0, 80)) : timeline;
    }

    private Overview buildOverview(List<Section> sections, LearningResult learning, BigDecimal volunteerHours,
                                   int activeMonths, List<Item> allItems) {
        Map<String, Section> byCode = sections.stream().collect(Collectors.toMap(Section::getCode, Function.identity()));
        int total = sections.stream().mapToInt(s -> s.getCount() == null ? 0 : s.getCount()).sum();
        Section top = sections.stream().max(Comparator.comparingInt(s -> s.getCount() == null ? 0 : s.getCount())).orElse(null);
        LocalDate first = null;
        LocalDate last = null;
        for (Item item : allItems) {
            LocalDate d = parseDate(item.getDate());
            if (d == null) {
                continue;
            }
            if (first == null || d.isBefore(first)) {
                first = d;
            }
            if (last == null || d.isAfter(last)) {
                last = d;
            }
        }
        LearningSummary ls = learning.summary();
        return Overview.builder()
                .totalRecords(total)
                .honorCount(byCode.get("honor").getCount())
                .activityCount(byCode.get("activity").getCount())
                .volunteerCount(byCode.get("volunteer").getCount())
                .practiceCount(byCode.get("practice").getCount())
                .studyCount(byCode.get("study").getCount())
                .volunteerHours(scale2(volunteerHours))
                .activeMonths(activeMonths)
                .totalCourses(ls.getTotalCourses())
                .totalCredits(ls.getTotalCredits())
                .averageScore(ls.getAverageScore())
                .weightedGpa(ls.getWeightedGpa())
                .rankInClass(ls.getRankInClass())
                .rankInMajor(ls.getRankInMajor())
                .firstRecordDate(first == null ? null : first.toString())
                .lastRecordDate(last == null ? null : last.toString())
                .topCategory(top == null || top.getCount() == 0 ? null : top.getCode())
                .topCategoryName(top == null || top.getCount() == 0 ? null : top.getName())
                .build();
    }

    // ==================== 快照哈希 ====================

    private String computeSnapshotHash(AnnualReportContent content) {
        try {
            Map<String, Object> canonical = new LinkedHashMap<>();
            canonical.put("year", content.getYear());
            canonical.put("student", content.getStudent());
            canonical.put("overview", content.getOverview());
            canonical.put("sections", content.getSections());
            canonical.put("learning", content.getLearning());
            canonical.put("timeline", content.getTimeline());
            canonical.put("monthlyDistribution", content.getMonthlyDistribution());
            canonical.put("categoryDistribution", content.getCategoryDistribution());
            canonical.put("dataQuality", content.getDataQuality());
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算年度报告数据快照失败", e);
        }
    }

    // ==================== 工具方法 ====================

    private Item.ItemBuilder baseItem(String sourceType, Long sourceId, String category, String typeLabel,
                                      String title, LocalDate date) {
        return Item.builder()
                .id(sourceType + "-" + sourceId)
                .sourceType(sourceType)
                .sourceId(sourceId)
                .category(category)
                .typeLabel(typeLabel)
                .title(cleanTitle(title))
                .date(date == null ? null : date.toString())
                .dateLabel(date == null ? null : date.format(DATE_LABEL))
                .tags(new ArrayList<>())
                .highlight(false);
    }

    private static <T> Map<Long, T> toMap(List<T> list, Function<T, Long> keyFn) {
        return list.stream().collect(Collectors.toMap(keyFn, Function.identity(), (a, b) -> a));
    }

    private static boolean semesterOverlaps(Semester semester, LocalDate yearStart, LocalDate yearEnd) {
        if (semester.getStartDate() != null && semester.getEndDate() != null) {
            return !semester.getStartDate().isAfter(yearEnd) && !semester.getEndDate().isBefore(yearStart);
        }
        if (semester.getCreatedAt() != null) {
            return semester.getCreatedAt().getYear() == yearStart.getYear();
        }
        return false;
    }

    private static LocalDate clampSemesterDate(Semester semester, LocalDate yearStart, LocalDate yearEnd) {
        LocalDate start = semester.getStartDate();
        LocalDate end = semester.getEndDate();
        if (start != null && !start.isBefore(yearStart) && !start.isAfter(yearEnd)) {
            return start;
        }
        if (end != null && !end.isBefore(yearStart) && !end.isAfter(yearEnd)) {
            return end;
        }
        return yearStart;
    }

    private static LocalDateTime firstNonNull(LocalDateTime... values) {
        for (LocalDateTime v : values) {
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static LocalDate parseDate(String value) {
        if (!hasText(value)) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isValidTitle(String title) {
        if (!hasText(title)) {
            return false;
        }
        String normalized = Normalizer.normalize(stripSeedPrefix(title), Normalizer.Form.NFKC)
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
        return !normalized.isEmpty() && !PLACEHOLDER_TITLE.matcher(normalized).matches();
    }

    private static String cleanTitle(String title) {
        if (title == null) {
            return "";
        }
        return MULTI_SPACE.matcher(stripSeedPrefix(title)).replaceAll(" ").trim();
    }

    private static String stripSeedPrefix(String title) {
        String t = title == null ? "" : title.trim();
        String stripped = SEED_TITLE_PREFIX.matcher(t).replaceFirst("").trim();
        return stripped.isEmpty() ? t : stripped;
    }

    private static String normalizeKey(String value) {
        if (value == null) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean isVolunteerText(String text) {
        if (!hasText(text)) {
            return false;
        }
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("志愿") || t.contains("公益") || t.contains("义工") || t.contains("支教")
                || t.contains("无偿") || t.contains("献血") || t.contains("社区服务") || t.contains("赛会服务")
                || t.contains("迎新");
    }

    private static List<String> tags(String... values) {
        List<String> tags = new ArrayList<>();
        for (String v : values) {
            String t = trimToNull(v);
            if (t != null && !tags.contains(t)) {
                tags.add(t);
            }
        }
        return tags;
    }

    private static String joinNonBlank(String delimiter, String... values) {
        List<String> parts = new ArrayList<>();
        for (String v : values) {
            String t = trimToNull(v);
            if (t != null) {
                parts.add(t);
            }
        }
        return parts.isEmpty() ? null : String.join(delimiter, parts);
    }

    private static String period(LocalDate start, LocalDate end) {
        if (start == null && end == null) {
            return null;
        }
        String s = start == null ? "—" : start.format(DATE_LABEL);
        String e = end == null ? "至今" : end.format(DATE_LABEL);
        return s + " — " + e;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String t = MULTI_SPACE.matcher(value.trim()).replaceAll(" ");
        return t.isEmpty() ? null : t;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String t = MULTI_SPACE.matcher(value.trim()).replaceAll(" ");
        if (t.length() <= max) {
            return t.isEmpty() ? null : t;
        }
        return t.substring(0, max) + "…";
    }

    private static BigDecimal scale2(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    /** 去除小数末尾无意义的 0，如 12.00 → 12、3.50 → 3.5 */
    public static String plain(BigDecimal value) {
        if (value == null) {
            return "";
        }
        return value.stripTrailingZeros().toPlainString();
    }
}
