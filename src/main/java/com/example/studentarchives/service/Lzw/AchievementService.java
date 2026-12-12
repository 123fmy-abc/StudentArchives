package com.example.studentarchives.service.Lzw;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Lzw.achievement.request.AchievementSaveRequest;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementDetailResponse;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementDownloadTicketResponse;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementListItemResponse;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementListResponse;
import com.example.studentarchives.entity.archive.AchievementCertificate;
import com.example.studentarchives.entity.file.AttachmentRelation;
import com.example.studentarchives.entity.foundation.Dictionary;
import com.example.studentarchives.entity.org.Semester;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.enums.AttachmentBizTypeEnum;
import com.example.studentarchives.enums.FileStatusEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.AchievementCertificateRepository;
import com.example.studentarchives.repository.AttachmentRelationRepository;
import com.example.studentarchives.repository.DictionaryRepository;
import com.example.studentarchives.repository.SemesterRepository;
import com.example.studentarchives.repository.UserRepository;
import com.example.studentarchives.service.Fmy.CommonService;
import com.example.studentarchives.service.Fmy.OssFileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 成果墙服务（证书集合）
 * <p>
 * 成果墙是独立的证书集合，数据源为 {@code achievement_certificates} +
 * {@code file_uploads}（{@code biz_type='achievement_certificate'}），
 * <strong>不与 archives 共用记录</strong>：只有学生手动上传的证书才会展示在墙上。
 * <p>
 * 申报时从成果墙选择证书，凭详情返回的 {@code certificateId}/{@code extra}/
 * {@code evidenceFileIds} 带出证书信息；申报接口提交成功后把证书标记为「已申报」
 * 并关联 {@code archive_id}，一条证书最多用于一条申报。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AchievementService {

    private static final String BIZ_TYPE_CERTIFICATE = AttachmentBizTypeEnum.ACHIEVEMENT_CERTIFICATE.getValue();

    private static final DateTimeFormatter ISO_DATETIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter ISO_WITH_ZONE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private static final String CATEGORY_HONOR = "honor";
    private static final String CATEGORY_CONTEST = "contest";
    private static final String CATEGORY_PRACTICE = "practice";
    private static final String CATEGORY_RESEARCH = "research";
    private static final String CATEGORY_COMPLETION = "completion";
    private static final String CATEGORY_OTHER = "other";

    private static final Map<String, String> CATEGORY_LABELS = Map.of(
            CATEGORY_HONOR, "荣誉",
            CATEGORY_CONTEST, "竞赛",
            CATEGORY_PRACTICE, "实践",
            CATEGORY_RESEARCH, "科研",
            CATEGORY_COMPLETION, "结课",
            CATEGORY_OTHER, "其他"
    );

    private final AchievementCertificateRepository certificateRepository;
    private final AttachmentRelationRepository attachmentRelationRepository;
    private final SemesterRepository semesterRepository;
    private final UserRepository userRepository;
    private final DictionaryRepository dictionaryRepository;
    private final CommonService commonService;
    private final OssFileService ossFileService;

    // ==================== 列表 ====================

    @Transactional(readOnly = true)
    public AchievementListResponse list(String category, Long semesterId,
                                        String keyword, String sort, int page, int perPage, Long userId) {
        List<AchievementCertificate> all = certificateRepository.findByUserId(userId);

        int safePage = Math.max(page, 1);
        int safePerPage = Math.min(Math.max(perPage, 1), 50);

        List<AchievementCertificate> filtered = all.stream()
                .filter(c -> matchesCategory(c, category))
                .filter(c -> semesterId == null || semesterId.equals(c.getSemesterId()))
                .filter(c -> matchesKeyword(c, keyword))
                .sorted(comparatorOf(sort))
                .toList();

        int total = filtered.size();
        int totalPages = total == 0 ? 0 : (total + safePerPage - 1) / safePerPage;
        int from = Math.min((safePage - 1) * safePerPage, total);
        int to = Math.min(from + safePerPage, total);
        List<AchievementCertificate> pageItems = filtered.subList(from, to);

        List<Long> pageIds = pageItems.stream().map(AchievementCertificate::getId).toList();
        Map<Long, Integer> fileCounts = loadFileCounts(pageIds);
        Map<Long, AttachmentRelation> covers = loadCovers(pageIds);
        DictCache dict = new DictCache();

        List<AchievementListItemResponse> items = pageItems.stream()
                .map(c -> toListItem(c, fileCounts, covers, dict))
                .toList();

        return AchievementListResponse.builder()
                .list(items)
                .counts(buildCounts(all))
                .pagination(AchievementListResponse.Pagination.builder()
                        .page(safePage)
                        .perPage(safePerPage)
                        .total(total)
                        .totalPages(totalPages)
                        .build())
                .build();
    }

    // ==================== 详情 ====================

    @Transactional(readOnly = true)
    public AchievementDetailResponse detail(String id, Long userId) {
        AchievementCertificate cert = findOwnedCertificate(id, userId);
        List<AttachmentRelation> files = filesOf(cert.getId());
        Map<Long, String> semesterNames = loadSemesterNames(List.of(cert));
        DictCache dict = new DictCache();

        String semesterId = cert.getSemesterId() == null ? null : String.valueOf(cert.getSemesterId());
        String semesterName = cert.getSemesterId() == null ? null : semesterNames.get(cert.getSemesterId());
        String level = dict.label(cert.getAwardLevel(), "award_level");
        String role = dict.label(cert.getParticipantRole(), "participant_role");

        List<Long> evidenceFileIds = files.stream().map(AttachmentRelation::getId).toList();
        Map<String, Object> extra = buildPrefill(cert, evidenceFileIds);

        return AchievementDetailResponse.builder()
                .id(String.valueOf(cert.getId()))
                .title(cert.getTitle())
                .category(categoryOf(cert))
                .categoryLabel(CATEGORY_LABELS.get(categoryOf(cert)))
                .level(level)
                .issuer(nvl(cert.getIssuer()))
                .certificateNo(nvl(cert.getCertificateNo()))
                .participantRole(role)
                .eventAt(formatDate(cert.getEventAt()))
                .semester(semesterId == null ? null : AchievementDetailResponse.SemesterInfo.builder()
                        .id(semesterId)
                        .name(nvl(semesterName))
                        .build())
                .attachments(files.stream().map(this::toAttachment).toList())
                .evidenceFileIds(evidenceFileIds)
                .extra(extra)
                .fields(buildFields(cert, level, role, semesterName))
                .updatedAt(formatDateTime(cert.getUpdatedAt()))
                .build();
    }

    // ==================== 新增 / 编辑 ====================

    /**
     * 手动上传证书入墙：只写 achievement_certificates，不创建任何申报记录。
     */
    @Transactional
    public AchievementDetailResponse create(AchievementSaveRequest req, Long userId) {
        User user = loadUser(userId);
        Long schoolId = user.getSchoolId() != null ? user.getSchoolId() : 1L;

        if (isBlank(req.getTitle())) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "证书名称不能为空");
        }
        if (req.getEvidenceFileIds() == null || req.getEvidenceFileIds().isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "请至少上传 1 份证书文件");
        }
        requireNotFuture(req.getEventAt(), "获得时间");

        AchievementCertificate cert = new AchievementCertificate();
        cert.setSchoolId(schoolId);
        cert.setUserId(userId);
        cert.setTitle(req.getTitle().trim());
        cert.setCategory(normalizeCategory(req.getCategory()));
        cert.setEventAt(req.getEventAt());
        cert.setSemesterId(resolveSemesterId(schoolId, req.getSemesterId(), req.getEventAt()));
        cert.setIssuer(trimToNull(req.getIssuer()));
        cert.setCertificateNo(trimToNull(req.getCertificateNo()));
        cert.setAwardLevel(trimToNull(req.getAwardLevel()));
        cert.setParticipantRole(trimToNull(req.getParticipantRole()));
        cert = certificateRepository.save(cert);

        bindFiles(req.getEvidenceFileIds(), userId, cert.getId());

        return detail(String.valueOf(cert.getId()), userId);
    }

    /**
     * 编辑证书（字段补丁语义）。
     */
    @Transactional
    public AchievementDetailResponse update(String id, AchievementSaveRequest req, Long userId) {
        AchievementCertificate cert = findOwnedCertificate(id, userId);

        if (req.getTitle() != null) {
            if (req.getTitle().isBlank()) {
                throw new BusinessException(ResultCode.PARAM_MISSING, "证书名称不能为空");
            }
            cert.setTitle(req.getTitle().trim());
        }
        if (req.getCategory() != null) {
            cert.setCategory(normalizeCategory(req.getCategory()));
        }
        if (req.getEventAt() != null) {
            requireNotFuture(req.getEventAt(), "获得时间");
            cert.setEventAt(req.getEventAt());
        }
        if (req.getSemesterId() != null) {
            cert.setSemesterId(req.getSemesterId());
        } else if (req.getEventAt() != null) {
            Long resolved = resolveSemesterId(cert.getSchoolId(), null, req.getEventAt());
            if (resolved != null) {
                cert.setSemesterId(resolved);
            }
        }
        if (req.getIssuer() != null) {
            cert.setIssuer(trimToNull(req.getIssuer()));
        }
        if (req.getCertificateNo() != null) {
            cert.setCertificateNo(trimToNull(req.getCertificateNo()));
        }
        if (req.getAwardLevel() != null) {
            cert.setAwardLevel(trimToNull(req.getAwardLevel()));
        }
        if (req.getParticipantRole() != null) {
            cert.setParticipantRole(trimToNull(req.getParticipantRole()));
        }
        certificateRepository.save(cert);

        if (req.getEvidenceFileIds() != null) {
            bindFiles(req.getEvidenceFileIds(), userId, cert.getId());
        }

        return detail(String.valueOf(cert.getId()), userId);
    }

    // ==================== 下载凭证 ====================

    @Transactional
    public AchievementDownloadTicketResponse downloadTicket(String certificateId, String fileId, Long userId) {
        AchievementCertificate cert = findOwnedCertificate(certificateId, userId);

        long attachmentId;
        try {
            attachmentId = Long.parseLong(fileId);
        } catch (NumberFormatException e) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在");
        }

        AttachmentRelation attachment = attachmentRelationRepository.findByIdAndUserId(attachmentId, userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在"));
        if (!BIZ_TYPE_CERTIFICATE.equals(attachment.getBizType())
                || !Objects.equals(attachment.getBizId(), cert.getId())) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在");
        }

        String url = commonService.downloadFile(attachment.getId(), userId);

        return AchievementDownloadTicketResponse.builder()
                .url(url)
                .fileName(composeDownloadName(userId, cert, attachment))
                .mimeType(attachment.getMimeType())
                .size(attachment.getFileSize())
                .expiresAt(LocalDateTime.now().plusMinutes(10)
                        .atZone(ZoneId.systemDefault())
                        .format(ISO_WITH_ZONE))
                .build();
    }

    // ==================== 映射与组装 ====================

    private AchievementListItemResponse toListItem(AchievementCertificate cert,
                                                   Map<Long, Integer> fileCounts,
                                                   Map<Long, AttachmentRelation> covers,
                                                   DictCache dict) {
        String category = categoryOf(cert);
        return AchievementListItemResponse.builder()
                .id(String.valueOf(cert.getId()))
                .title(cert.getTitle())
                .category(category)
                .categoryLabel(CATEGORY_LABELS.get(category))
                .level(dict.label(cert.getAwardLevel(), "award_level"))
                .issuer(nvl(cert.getIssuer()))
                .certificateNo(nvl(cert.getCertificateNo()))
                .eventAt(formatDate(cert.getEventAt()))
                .thumbnailUrl(thumbnailUrlOf(covers.get(cert.getId())))
                .fileCount(fileCounts.getOrDefault(cert.getId(), 0))
                .updatedAt(formatDateTime(cert.getUpdatedAt()))
                .build();
    }

    /**
     * 申报预填字段：key 与申报接口请求体字段名一致，value 为库中原始编码/原文。
     */
    private Map<String, Object> buildPrefill(AchievementCertificate cert, List<Long> evidenceFileIds) {
        Map<String, Object> extra = new LinkedHashMap<>();
        putPrefill(extra, "certificateName", cert.getTitle());
        putPrefill(extra, "obtainedTime", formatDate(cert.getEventAt()));
        putPrefill(extra, "issuingUnit", cert.getIssuer());
        putPrefill(extra, "certificateNo", cert.getCertificateNo());
        putPrefill(extra, "awardLevel", cert.getAwardLevel());
        putPrefill(extra, "participantRole", cert.getParticipantRole());
        putPrefill(extra, "semesterId", cert.getSemesterId());
        putPrefill(extra, "evidenceFileIds", evidenceFileIds);
        return extra;
    }

    private List<AchievementDetailResponse.FieldInfo> buildFields(AchievementCertificate cert, String level,
                                                                  String role, String semesterName) {
        List<AchievementDetailResponse.FieldInfo> fields = new ArrayList<>();
        fields.add(field("类型", CATEGORY_LABELS.get(categoryOf(cert))));
        addField(fields, "等级", level);
        addField(fields, "颁发单位", cert.getIssuer());
        addField(fields, "证书编号", cert.getCertificateNo());
        addField(fields, "个人角色", role);
        addField(fields, "学期", semesterName);
        return fields;
    }

    private AchievementDetailResponse.AttachmentInfo toAttachment(AttachmentRelation file) {
        // 直接返回 OSS 签名 URL：图片/PDF 可内嵌预览，其余类型仅下载
        String url = null;
        try {
            url = ossFileService.getFileUrl(file.getFilePath(), file.getOriginalName());
        } catch (Exception e) {
            // 签名失败不影响详情信息展示，仅附件链接为空
            log.warn("生成证书附件签名 URL 失败: fileId={}", file.getId(), e);
        }
        return AchievementDetailResponse.AttachmentInfo.builder()
                .fileId(String.valueOf(file.getId()))
                .fileName(file.getOriginalName())
                .mimeType(file.getMimeType())
                .size(file.getFileSize())
                .url(url)
                .previewUrl(isPreviewable(file.getMimeType()) ? url : null)
                .uploadedAt(formatDateTime(file.getCreatedAt()))
                .isPrimary(file.getSortOrder() != null && file.getSortOrder() == 0)
                .sortOrder(file.getSortOrder())
                .build();
    }

    // ==================== 分类 / 状态 ====================

    private static String categoryOf(AchievementCertificate cert) {
        String category = cert.getCategory();
        return category != null && CATEGORY_LABELS.containsKey(category) ? category : CATEGORY_OTHER;
    }

    private static String normalizeCategory(String category) {
        if (isBlank(category)) return CATEGORY_HONOR;
        String cat = category.trim().toLowerCase(Locale.ROOT);
        if (!CATEGORY_LABELS.containsKey(cat)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的成果墙分类：" + category);
        }
        return cat;
    }

    private static boolean matchesCategory(AchievementCertificate cert, String category) {
        if (isBlank(category) || "all".equalsIgnoreCase(category)) return true;
        return categoryOf(cert).equalsIgnoreCase(category.trim());
    }

    private static boolean matchesKeyword(AchievementCertificate cert, String keyword) {
        if (isBlank(keyword)) return true;
        return cert.getTitle() != null && cert.getTitle().toLowerCase(Locale.ROOT)
                .contains(keyword.trim().toLowerCase(Locale.ROOT));
    }

    private static Comparator<AchievementCertificate> comparatorOf(String sort) {
        String s = isBlank(sort) ? "date_desc" : sort.trim().toLowerCase(Locale.ROOT);
        Comparator<AchievementCertificate> byIdDesc = Comparator.comparing(
                AchievementCertificate::getId, Comparator.nullsLast(Comparator.reverseOrder()));
        return switch (s) {
            case "date_asc" -> Comparator.comparing(
                    AchievementCertificate::getEventAt, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(byIdDesc);
            case "updated_desc" -> Comparator.comparing(
                    AchievementCertificate::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(byIdDesc);
            default -> Comparator.comparing(
                    AchievementCertificate::getEventAt, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(byIdDesc);
        };
    }

    // ==================== 统计 ====================

    private AchievementListResponse.Counts buildCounts(List<AchievementCertificate> certificates) {
        long honor = 0, contest = 0, practice = 0, research = 0, completion = 0, other = 0;
        for (AchievementCertificate c : certificates) {
            switch (categoryOf(c)) {
                case CATEGORY_HONOR -> honor++;
                case CATEGORY_CONTEST -> contest++;
                case CATEGORY_PRACTICE -> practice++;
                case CATEGORY_RESEARCH -> research++;
                case CATEGORY_COMPLETION -> completion++;
                default -> other++;
            }
        }
        return AchievementListResponse.Counts.builder()
                .all(certificates.size())
                .honor(honor)
                .contest(contest)
                .practice(practice)
                .research(research)
                .completion(completion)
                .other(other)
                .build();
    }

    // ==================== 文件 ====================

    private List<AttachmentRelation> filesOf(Long certificateId) {
        return attachmentRelationRepository
                .findByBizTypeAndBizIdOrderBySortOrderAsc(BIZ_TYPE_CERTIFICATE, certificateId);
    }

    private Map<Long, Integer> loadFileCounts(List<Long> certificateIds) {
        if (certificateIds.isEmpty()) return Map.of();
        return attachmentRelationRepository.findByBizTypeAndBizIdIn(BIZ_TYPE_CERTIFICATE, certificateIds)
                .stream()
                .collect(Collectors.groupingBy(AttachmentRelation::getBizId, Collectors.summingInt(f -> 1)));
    }

    /** 每个证书取一张图片作为封面；同证书多图时按 sortOrder 升序、再按 id 升序取第一张 */
    private Map<Long, AttachmentRelation> loadCovers(List<Long> certificateIds) {
        if (certificateIds.isEmpty()) return Map.of();
        return attachmentRelationRepository.findByBizTypeAndBizIdIn(BIZ_TYPE_CERTIFICATE, certificateIds)
                .stream()
                .filter(f -> isImage(f.getMimeType()))
                .collect(Collectors.toMap(
                        AttachmentRelation::getBizId,
                        Function.identity(),
                        (a, b) -> isBetterCover(a, b) ? a : b));
    }

    private static boolean isBetterCover(AttachmentRelation a, AttachmentRelation b) {
        int sa = a.getSortOrder() == null ? Integer.MAX_VALUE : a.getSortOrder();
        int sb = b.getSortOrder() == null ? Integer.MAX_VALUE : b.getSortOrder();
        if (sa != sb) return sa < sb;
        return a.getId() != null && b.getId() != null && a.getId() < b.getId();
    }

    /** 证书封面图签名 URL；无图片附件时为 null（前端展示占位图） */
    private String thumbnailUrlOf(AttachmentRelation file) {
        if (file == null) return null;
        try {
            return ossFileService.getFileUrl(file.getFilePath());
        } catch (Exception e) {
            // 单张封面签名失败不影响整个成果墙列表
            log.warn("生成证书封面签名 URL 失败: fileId={}", file.getId(), e);
            return null;
        }
    }

    private static boolean isImage(String mimeType) {
        return mimeType != null && mimeType.startsWith("image/");
    }

    private static boolean isPreviewable(String mimeType) {
        return isImage(mimeType) || "application/pdf".equalsIgnoreCase(mimeType);
    }

    private void bindFiles(List<Long> fileIds, Long userId, Long certificateId) {
        if (fileIds == null || fileIds.isEmpty()) {
            return;
        }
        for (Long fileId : fileIds) {
            bindFile(fileId, userId, certificateId);
        }
    }

    private void bindFile(Long fileId, Long userId, Long certificateId) {
        AttachmentRelation relation = attachmentRelationRepository.findByIdAndUserId(fileId, userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在"));
        if (relation.getDeletedAt() != null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在");
        }
        FileStatusEnum fileStatus = FileStatusEnum.of(relation.getFileStatus());
        // 幂等：已绑定本证书直接放行，重复保存不会报错
        if (fileStatus == FileStatusEnum.BOUND
                && BIZ_TYPE_CERTIFICATE.equals(relation.getBizType())
                && certificateId.equals(relation.getBizId())) {
            return;
        }
        if (fileStatus == null || !fileStatus.isBindable()) {
            throw new BusinessException(ResultCode.BIZ_STATUS_NOT_OPERABLE, "文件已关联，不能重复绑定");
        }
        relation.setBizType(BIZ_TYPE_CERTIFICATE);
        relation.setBizId(certificateId);
        relation.setFileStatus(FileStatusEnum.BOUND.getValue());
        relation.setTempExpireAt(null);
        attachmentRelationRepository.save(relation);
    }

    // ==================== 查询辅助 ====================

    private AchievementCertificate findOwnedCertificate(String id, Long userId) {
        long certificateId;
        try {
            certificateId = Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "证书不存在或已删除");
        }
        return certificateRepository.findByIdAndUserId(certificateId, userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "证书不存在或已删除"));
    }

    private User loadUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ResultCode.TOKEN_INVALID, "用户不存在"));
    }

    private Map<Long, String> loadSemesterNames(Collection<AchievementCertificate> certificates) {
        Set<Long> ids = certificates.stream()
                .map(AchievementCertificate::getSemesterId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return semesterRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Semester::getId, Semester::getName));
    }

    /** 未显式指定学期时，按获得时间归集到覆盖该日期的启用学期；未命中返回 null */
    private Long resolveSemesterId(Long schoolId, Long semesterId, LocalDate eventAt) {
        if (semesterId != null) {
            return semesterId;
        }
        if (eventAt == null) {
            return null;
        }
        return semesterRepository.findActiveBySchoolIdAndDate(schoolId, eventAt).stream()
                .findFirst()
                .map(Semester::getId)
                .orElse(null);
    }

    private void requireNotFuture(LocalDate value, String label) {
        if (value != null && value.isAfter(LocalDate.now())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, label + "不能大于当前时间");
        }
    }

    private String composeDownloadName(Long userId, AchievementCertificate cert, AttachmentRelation attachment) {
        String userNo = userRepository.findById(userId).map(User::getUserNo).orElse("");
        String date = cert.getEventAt() == null ? "" : cert.getEventAt().toString().replace("-", "");
        String ext = "";
        String original = attachment.getOriginalName();
        int dot = original == null ? -1 : original.lastIndexOf('.');
        if (dot >= 0) ext = original.substring(dot);
        String name = (userNo + "_" + cert.getTitle() + "_" + date).replaceAll("[\\\\/:*?\"<>|]", "_");
        return name + ext;
    }

    // ==================== 格式化 ====================

    private static String formatDate(LocalDate date) {
        return date == null ? "" : date.toString();
    }

    private static String formatDateTime(LocalDateTime value) {
        return value == null ? "" : value.format(ISO_DATETIME);
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static void putPrefill(Map<String, Object> extra, String key, Object value) {
        if (value == null) return;
        if (value instanceof String s && s.isBlank()) return;
        extra.put(key, value);
    }

    private static AchievementDetailResponse.FieldInfo field(String label, String value) {
        return AchievementDetailResponse.FieldInfo.builder().label(label).value(nvl(value)).build();
    }

    private static void addField(List<AchievementDetailResponse.FieldInfo> fields, String label, String value) {
        if (value != null && !value.isBlank()) {
            fields.add(field(label, value));
        }
    }

    // ==================== 内部结构 ====================

    /**
     * 单次请求内的字典编码 → 显示名缓存。
     * 字典未命中时回退原始值（兼容自由文本）。
     */
    private final class DictCache {
        private final Map<String, Map<String, String>> cache = new HashMap<>();

        private String label(String code, String... dictTypes) {
            if (code == null || code.isBlank()) return "";
            for (String type : dictTypes) {
                Map<String, String> map = cache.computeIfAbsent(type, t ->
                        dictionaryRepository.findActiveByDictType(t).stream()
                                .collect(Collectors.toMap(Dictionary::getDictCode, Dictionary::getDictName, (a, b) -> a)));
                String name = map.get(code);
                if (name != null) return name;
            }
            return code;
        }
    }
}
