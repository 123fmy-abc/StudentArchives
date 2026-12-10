package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.entity.suggestion.SuggestionTerm;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.SuggestionTermRepository;
import com.example.studentarchives.repository.UserRepository;
import com.example.studentarchives.service.common.AdminAuthService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SuggestionService {

    /** 竞赛名称联想分类 */
    private static final String CATEGORY_COMPETITION = "competition";
    /** 来源：管理员导入的竞赛库 */
    private static final String SOURCE_COMPETITION_LIBRARY = "competition_library";
    /** 统一词库导入权限码（admin 角色直通，教师需被授予该权限码）；值沿用 V66 标识，避免既有授权失效 */
    private static final String PERMISSION_LIBRARY_IMPORT = "competition:library:import";
    /** 证书名称联想分类 */
    private static final String CATEGORY_CERTIFICATE = "certificate";
    /** 发证单位联想分类 */
    private static final String CATEGORY_ISSUING_UNIT = "issuing_unit";
    /** 来源：管理员导入的证书目录 */
    private static final String SOURCE_CERTIFICATE_LIBRARY = "certificate_library";

    private final SuggestionTermRepository termRepository;
    private final UserRepository userRepository;
    private final EntityManager entityManager;
    private final AdminAuthService adminAuthService;
    private final GradeImportFileParser fileParser;

    private static final Map<String, String> FIELD_CATEGORY = Map.ofEntries(
            Map.entry("competition", "competition"),
            Map.entry("竞赛名称", "competition"),
            Map.entry("company", "company"),
            Map.entry("公司名称", "company"),
            Map.entry("project", "project"),
            Map.entry("项目名称", "project"),
            Map.entry("award", "award"),
            Map.entry("奖项名称", "award"),
            Map.entry("certificate", "certificate"),
            Map.entry("证书名称", "certificate"),
            Map.entry("issuing_unit", "issuing_unit"),
            Map.entry("发证单位", "issuing_unit"),
            Map.entry("internship_company", "internship_company"),
            Map.entry("实习公司", "internship_company"),
            Map.entry("department", "department"),
            Map.entry("部门", "department"),
            Map.entry("activity", "activity"),
            Map.entry("活动名称", "activity"),
            Map.entry("organization_unit", "organization_unit"),
            Map.entry("组织单位", "organization_unit")
    );

    /**
     * 各分类的历史词条聚合 SQL：返回 (词条, 提交次数)。
     * <p>仅统计本校、非草稿（status &lt;&gt; 0）的已提交记录；提交次数即热度排序权重。</p>
     */
    private static final Map<String, String> HISTORY_SQL = Map.ofEntries(
            Map.entry("competition", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(ac.competition_name) AS term
                        FROM archive_competitions ac
                        JOIN archives a ON a.id = ac.archive_id AND a.deleted_at IS NULL
                        WHERE ac.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND ac.competition_name IS NOT NULL AND TRIM(ac.competition_name) <> ''
                          AND (:kw = '' OR ac.competition_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("company", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(v.company_name) AS term
                        FROM archive_innovations v
                        JOIN archives a ON a.id = v.archive_id AND a.deleted_at IS NULL
                        WHERE v.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND v.company_name IS NOT NULL AND TRIM(v.company_name) <> ''
                          AND (:kw = '' OR v.company_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("internship_company", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(i.company_name) AS term
                        FROM archive_internships i
                        JOIN archives a ON a.id = i.archive_id AND a.deleted_at IS NULL
                        WHERE i.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND i.company_name IS NOT NULL AND TRIM(i.company_name) <> ''
                          AND (:kw = '' OR i.company_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("project", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(p.project_name) AS term FROM archive_training_projects p
                        JOIN archives a ON a.id = p.archive_id AND a.deleted_at IS NULL
                        WHERE p.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND p.project_name IS NOT NULL AND TRIM(p.project_name) <> ''
                          AND (:kw = '' OR p.project_name LIKE CONCAT(:kw, '%'))
                        UNION ALL
                        SELECT TRIM(r.project_name) FROM archive_researches r
                        JOIN archives a ON a.id = r.archive_id AND a.deleted_at IS NULL
                        WHERE r.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND r.project_name IS NOT NULL AND TRIM(r.project_name) <> ''
                          AND (:kw = '' OR r.project_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("award", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(s.scholarship_name) AS term
                        FROM archive_scholarships s
                        JOIN archives a ON a.id = s.archive_id AND a.deleted_at IS NULL
                        WHERE s.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND s.scholarship_name IS NOT NULL AND TRIM(s.scholarship_name) <> ''
                          AND (:kw = '' OR s.scholarship_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("certificate", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(c.certificate_name) AS term
                        FROM archive_certificates c
                        JOIN archives a ON a.id = c.archive_id AND a.deleted_at IS NULL
                        WHERE c.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND c.certificate_name IS NOT NULL AND TRIM(c.certificate_name) <> ''
                          AND (:kw = '' OR c.certificate_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("issuing_unit", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(c.issuing_unit) AS term FROM archive_certificates c
                        JOIN archives a ON a.id = c.archive_id AND a.deleted_at IS NULL
                        WHERE c.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND c.issuing_unit IS NOT NULL AND TRIM(c.issuing_unit) <> ''
                          AND (:kw = '' OR c.issuing_unit LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("department", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(o.department) AS term
                        FROM archive_organizations o
                        JOIN archives a ON a.id = o.archive_id AND a.deleted_at IS NULL
                        WHERE o.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND o.department IS NOT NULL AND TRIM(o.department) <> ''
                          AND (:kw = '' OR o.department LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("activity", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(sp.activity_name) AS term
                        FROM archive_social_practices sp
                        JOIN archives a ON a.id = sp.archive_id AND a.deleted_at IS NULL
                        WHERE sp.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND sp.activity_name IS NOT NULL AND TRIM(sp.activity_name) <> ''
                          AND (:kw = '' OR sp.activity_name LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """),
            Map.entry("organization_unit", """
                    SELECT t.term AS term, COUNT(*) AS cnt FROM (
                        SELECT TRIM(sp.practice_unit) AS term
                        FROM archive_social_practices sp
                        JOIN archives a ON a.id = sp.archive_id AND a.deleted_at IS NULL
                        WHERE sp.deleted_at IS NULL AND a.school_id = :schoolId
                          AND a.status <> 0
                          AND sp.practice_unit IS NOT NULL AND TRIM(sp.practice_unit) <> ''
                          AND (:kw = '' OR sp.practice_unit LIKE CONCAT(:kw, '%'))
                    ) t GROUP BY t.term ORDER BY cnt DESC, t.term ASC LIMIT 300
                    """)
    );

    public Long resolveSchoolId(Long userId) {
        if (userId == null) {
            return null;
        }
        return userRepository.findById(userId)
                .map(User::getSchoolId)
                .orElse(null);
    }

    /**
     * 输入联想
     * <p>
     * 合并两类来源（均按学校隔离）：管理员导入的竞赛库词条、本校已提交档案的历史词条。
     * 词条按归一化文本去重，排序为：精确匹配 → 前缀匹配 → 其他，同档位内按提交次数（热度）
     * 降序，再按长度、字典序。
     */
    @Cacheable(cacheNames = "suggestions", key = "#p0 + ':' + #p1 + ':' + (#p2 ?: '') + ':' + #p3")
    @Transactional(readOnly = true)
    public List<String> suggest(Long schoolId, String field, String keyword, int limit) {
        if (schoolId == null) {
            return List.of();
        }
        String category = FIELD_CATEGORY.getOrDefault(field, field);
        String kw = normalize(keyword);

        // 归一化词条 → 展示词条（保持首次出现的写法）
        LinkedHashMap<String, String> terms = new LinkedHashMap<>();
        // 归一化词条 → 热度（提交次数）
        Map<String, Integer> counts = new HashMap<>();

        // 1) 词条表（管理员导入的竞赛库等种子词）
        List<SuggestionTerm> seeds = termRepository
                .findTop200BySchoolIdAndCategoryAndStatusAndNormalizedTermStartingWithOrderByUsageCountDescTermAsc(
                        schoolId, category, 1, kw);
        for (SuggestionTerm seed : seeds) {
            String key = normalize(seed.getTerm());
            if (key.isEmpty()) {
                continue;
            }
            terms.putIfAbsent(key, seed.getTerm());
            counts.merge(key, seed.getUsageCount() == null ? 0 : seed.getUsageCount(), Integer::sum);
        }

        // 2) 本校已提交历史（实时聚合，带提交次数）
        String sql = HISTORY_SQL.get(category);
        if (sql != null) {
            @SuppressWarnings("unchecked")
            List<Object[]> history = entityManager.createNativeQuery(sql)
                    .setParameter("schoolId", schoolId)
                    .setParameter("kw", kw)
                    .getResultList();
            for (Object[] row : history) {
                if (row == null || row[0] == null) {
                    continue;
                }
                String term = row[0].toString().trim();
                if (term.isEmpty()) {
                    continue;
                }
                String key = normalize(term);
                terms.putIfAbsent(key, term);
                counts.merge(key, row[1] instanceof Number n ? n.intValue() : 0, Integer::sum);
            }
        }

        int max = Math.max(1, Math.min(limit, 50));
        return terms.entrySet().stream()
                .filter(e -> kw.isEmpty() || e.getKey().startsWith(kw))
                .sorted(Comparator
                        .comparingInt((Map.Entry<String, String> e) -> rank(e.getKey(), kw))
                        .thenComparingInt((Map.Entry<String, String> e) -> -counts.getOrDefault(e.getKey(), 0))
                        .thenComparingInt((Map.Entry<String, String> e) -> e.getKey().length())
                        .thenComparing((Map.Entry<String, String> e) -> e.getValue()))
                .limit(max)
                .map(Map.Entry::getValue)
                .collect(Collectors.toList());
    }

    // ==================== 管理端：输入联想词库导入 ====================

    /**
     * 统一导入本校输入联想词库（竞赛库 / 证书目录）。
     * <p>
     * 扫描前 10 行表头自动识别类型：「竞赛名称」→ 竞赛库，「证书名称」→ 证书目录
     * （同时提取「发证机构 / 发证单位」列作为发证单位词条）；两者同时出现时必须通过
     * {@code type} 显式指定。
     *
     * @param operatorId 当前操作人用户 ID
     * @param file       词库文件（.xlsx / .csv）
     * @param type       可选，competition / certificate（兼容中文「竞赛」「证书」）
     * @return 导入结果
     */
    @CacheEvict(cacheNames = "suggestions", allEntries = true)
    @Transactional
    public LibraryImportResponse importLibrary(Long operatorId, MultipartFile file, String type) {
        adminAuthService.requireAdminOrPermission(operatorId, PERMISSION_LIBRARY_IMPORT);
        Long schoolId = adminAuthService.getOperatorSchoolId(operatorId);

        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "请上传词库文件");
        }
        String extension = extractExtension(file.getOriginalFilename());
        if (!GradeImportFileParser.EXT_XLSX.equalsIgnoreCase(extension)
                && !GradeImportFileParser.EXT_CSV.equalsIgnoreCase(extension)) {
            throw new BusinessException(ResultCode.FILE_FORMAT_ERROR, "不支持的文件格式，仅支持 .xlsx / .csv");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ResultCode.FILE_FORMAT_ERROR, "文件读取失败: " + e.getMessage());
        }
        List<List<String>> rows = fileParser.parseRows(bytes, extension);
        String resolvedType = resolveLibraryType(rows, type);

        if (CATEGORY_CERTIFICATE.equals(resolvedType)) {
            CertificateImportResponse result = importCertificateRows(schoolId, rows);
            return new LibraryImportResponse(resolvedType, result.totalCount(), result.insertCount(),
                    result.updateCount(), result.issuingUnitCount(), result.issuingUnitInsertCount(),
                    result.issuingUnitUpdateCount(), result.schoolId());
        }
        CompetitionImportResponse result = importCompetitionRows(schoolId, rows);
        return new LibraryImportResponse(resolvedType, result.totalCount(), result.insertCount(),
                result.updateCount(), null, null, null, result.schoolId());
    }

    /**
     * 判定导入类型：{@code type} 显式优先；未指定时按前 10 行表头推断。
     */
    private String resolveLibraryType(List<List<String>> rows, String type) {
        if (type != null && !type.isBlank()) {
            String value = type.trim().toLowerCase();
            if ("竞赛".equals(value)) {
                return CATEGORY_COMPETITION;
            }
            if ("证书".equals(value)) {
                return CATEGORY_CERTIFICATE;
            }
            if (CATEGORY_COMPETITION.equals(value) || CATEGORY_CERTIFICATE.equals(value)) {
                return value;
            }
            throw new BusinessException(ResultCode.DATA_VALIDATION_FAILED, "type 仅支持 competition / certificate");
        }
        boolean hasCompetition = false;
        boolean hasCertificate = false;
        int scanLimit = Math.min(rows.size(), 10);
        for (int r = 0; r < scanLimit; r++) {
            for (String cell : rows.get(r)) {
                if (cell == null) {
                    continue;
                }
                String text = cell.replace(" ", "");
                if (text.contains("竞赛名称")) {
                    hasCompetition = true;
                }
                if (text.contains("证书名称")) {
                    hasCertificate = true;
                }
            }
        }
        if (hasCompetition && hasCertificate) {
            throw new BusinessException(ResultCode.DATA_VALIDATION_FAILED,
                    "文件中同时存在「竞赛名称」与「证书名称」表头，请通过 type 指定导入类型");
        }
        if (hasCompetition) {
            return CATEGORY_COMPETITION;
        }
        if (hasCertificate) {
            return CATEGORY_CERTIFICATE;
        }
        throw new BusinessException(ResultCode.DATA_VALIDATION_FAILED,
                "未识别到「竞赛名称」或「证书名称」表头，请通过 type 指定导入类型");
    }

    /**
     * 导入本校竞赛库词条（识别「竞赛名称」列，无表头时取第一列）。
     * <p>
     * 词条按归一化文本去重后写入 {@code suggestion_terms}（source=competition_library），
     * 已存在则刷新展示文本并启用。
     */
    private CompetitionImportResponse importCompetitionRows(Long schoolId, List<List<String>> rows) {
        Map<String, String> names = extractCompetitionNames(rows);
        if (names.isEmpty()) {
            throw new BusinessException(ResultCode.DATA_VALIDATION_FAILED,
                    "未识别到竞赛名称，请确认文件包含「竞赛名称」表头，或为仅含竞赛名称的单列清单");
        }

        int inserted = 0;
        int updated = 0;
        for (Map.Entry<String, String> entry : names.entrySet()) {
            int state = upsertTerm(schoolId, CATEGORY_COMPETITION, SOURCE_COMPETITION_LIBRARY, entry);
            if (state == 1) {
                inserted++;
            } else if (state == 2) {
                updated++;
            }
        }
        return new CompetitionImportResponse(names.size(), inserted, updated, schoolId);
    }

    /**
     * 从原始单元格矩阵提取竞赛名称。
     * <p>前 10 行内查找包含「竞赛名称」的表头单元格并以其所在列取值；未找到表头时取第一列。
     */
    private Map<String, String> extractCompetitionNames(List<List<String>> rows) {
        Map<String, String> names = new LinkedHashMap<>();
        int headerRow = -1;
        int column = 0;
        int scanLimit = Math.min(rows.size(), 10);
        for (int r = 0; r < scanLimit && headerRow < 0; r++) {
            List<String> row = rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                String cell = row.get(c);
                if (cell != null && cell.replace(" ", "").contains("竞赛名称")) {
                    headerRow = r;
                    column = c;
                    break;
                }
            }
        }
        if (headerRow >= 0) {
            for (int r = headerRow + 1; r < rows.size(); r++) {
                List<String> row = rows.get(r);
                addCompetitionName(names, column < row.size() ? row.get(column) : null);
            }
        } else {
            for (List<String> row : rows) {
                addCompetitionName(names, row.isEmpty() ? null : row.get(0));
            }
        }
        return names;
    }

    /** 登记一个竞赛名称：去空白、跳过空值/序号/表头，按归一化文本去重 */
    private void addCompetitionName(Map<String, String> names, String raw) {
        if (raw == null) {
            return;
        }
        String name = raw.trim();
        if (name.isEmpty() || "序号".equals(name) || name.contains("竞赛名称")) {
            return;
        }
        if (name.chars().allMatch(Character::isDigit)) {
            return;
        }
        names.putIfAbsent(normalize(name), name);
    }

    /**
     * 导入本校证书目录：同时写入「证书名称」与「发证单位」两类词条。
     */
    private CertificateImportResponse importCertificateRows(Long schoolId, List<List<String>> rows) {
        CertificateRows extracted = extractCertificateRows(rows);
        if (extracted.certificates().isEmpty()) {
            throw new BusinessException(ResultCode.DATA_VALIDATION_FAILED,
                    "未识别到证书名称，请确认文件包含「证书名称」表头");
        }

        int inserted = 0;
        int updated = 0;
        for (Map.Entry<String, String> entry : extracted.certificates().entrySet()) {
            int state = upsertTerm(schoolId, CATEGORY_CERTIFICATE, SOURCE_CERTIFICATE_LIBRARY, entry);
            if (state == 1) {
                inserted++;
            } else if (state == 2) {
                updated++;
            }
        }
        int unitInserted = 0;
        int unitUpdated = 0;
        for (Map.Entry<String, String> entry : extracted.issuingUnits().entrySet()) {
            int state = upsertTerm(schoolId, CATEGORY_ISSUING_UNIT, SOURCE_CERTIFICATE_LIBRARY, entry);
            if (state == 1) {
                unitInserted++;
            } else if (state == 2) {
                unitUpdated++;
            }
        }
        return new CertificateImportResponse(extracted.certificates().size(), inserted, updated,
                extracted.issuingUnits().size(), unitInserted, unitUpdated, schoolId);
    }

    /**
     * 写入或刷新单个词条。
     *
     * @return 0=无变化 1=新增 2=更新
     */
    private int upsertTerm(Long schoolId, String category, String source, Map.Entry<String, String> entry) {
        String normalized = entry.getKey();
        String term = entry.getValue();
        Optional<SuggestionTerm> existing = termRepository
                .findBySchoolIdAndCategoryAndNormalizedTerm(schoolId, category, normalized);
        if (existing.isPresent()) {
            SuggestionTerm target = existing.get();
            boolean changed = false;
            if (!term.equals(target.getTerm())) {
                target.setTerm(term);
                changed = true;
            }
            if (!source.equals(target.getSource())) {
                target.setSource(source);
                changed = true;
            }
            if (!Integer.valueOf(1).equals(target.getStatus())) {
                target.setStatus(1);
                changed = true;
            }
            if (changed) {
                termRepository.save(target);
                return 2;
            }
            return 0;
        }
        SuggestionTerm created = new SuggestionTerm();
        created.setSchoolId(schoolId);
        created.setCategory(category);
        created.setTerm(term);
        created.setNormalizedTerm(normalized);
        created.setSource(source);
        created.setUsageCount(0);
        created.setStatus(1);
        termRepository.save(created);
        return 1;
    }

    /** 提取小写扩展名（不含点） */
    private String extractExtension(String filename) {
        if (filename == null) {
            return null;
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return null;
        }
        return filename.substring(dot + 1).toLowerCase();
    }

    public static String normalize(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        for (char c : input.trim().toCharArray()) {
            if (Character.isWhitespace(c)) {
                continue;
            }
            if (c >= '\uFF01' && c <= '\uFF5E') {
                c = (char) (c - 0xFEE0);
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /**
     * 从原始单元格矩阵提取证书名称与发证单位。
     * <p>前 10 行内查找包含「证书名称」的表头并以其所在列取值，同时查找「发证机构 / 发证单位」列；
     * 未找到表头时退化为第一列证书名称、第二列发证机构。
     */
    private CertificateRows extractCertificateRows(List<List<String>> rows) {
        Map<String, String> certificates = new LinkedHashMap<>();
        Map<String, String> issuingUnits = new LinkedHashMap<>();
        int headerRow = -1;
        int nameColumn = 0;
        int unitColumn = -1;
        int scanLimit = Math.min(rows.size(), 10);
        for (int r = 0; r < scanLimit && headerRow < 0; r++) {
            List<String> row = rows.get(r);
            for (int c = 0; c < row.size(); c++) {
                String cell = row.get(c);
                if (cell != null && cell.replace(" ", "").contains("证书名称")) {
                    headerRow = r;
                    nameColumn = c;
                    break;
                }
            }
        }
        if (headerRow >= 0) {
            List<String> header = rows.get(headerRow);
            for (int c = 0; c < header.size(); c++) {
                String cell = header.get(c);
                if (cell == null) {
                    continue;
                }
                String text = cell.replace(" ", "");
                if (text.contains("发证机构") || text.contains("发证单位")) {
                    unitColumn = c;
                    break;
                }
            }
            for (int r = headerRow + 1; r < rows.size(); r++) {
                List<String> row = rows.get(r);
                addCertificateName(certificates, nameColumn < row.size() ? row.get(nameColumn) : null);
                if (unitColumn >= 0) {
                    addIssuingUnit(issuingUnits, unitColumn < row.size() ? row.get(unitColumn) : null);
                }
            }
        } else {
            for (List<String> row : rows) {
                addCertificateName(certificates, row.isEmpty() ? null : row.get(0));
                addIssuingUnit(issuingUnits, row.size() < 2 ? null : row.get(1));
            }
        }
        return new CertificateRows(certificates, issuingUnits);
    }

    /** 登记一个证书名称：去空白、跳过空值/序号/表头，按归一化文本去重 */
    private void addCertificateName(Map<String, String> certificates, String raw) {
        if (raw == null) {
            return;
        }
        String name = raw.trim();
        if (name.isEmpty() || "序号".equals(name) || name.contains("证书名称")) {
            return;
        }
        if (name.chars().allMatch(Character::isDigit)) {
            return;
        }
        certificates.putIfAbsent(normalize(name), name);
    }

    /** 登记一个发证单位：去空白、跳过空值/序号/表头，按归一化文本去重 */
    private void addIssuingUnit(Map<String, String> issuingUnits, String raw) {
        if (raw == null) {
            return;
        }
        String unit = raw.trim();
        if (unit.isEmpty() || "序号".equals(unit) || unit.contains("发证机构") || unit.contains("发证单位")) {
            return;
        }
        if (unit.chars().allMatch(Character::isDigit)) {
            return;
        }
        issuingUnits.putIfAbsent(normalize(unit), unit);
    }

    /** 匹配档位：0=精确 1=前缀 2=其他（入参均为归一化文本） */
    private static int rank(String normalizedTerm, String kw) {
        if (normalizedTerm.equals(kw)) {
            return 0;
        }
        return normalizedTerm.startsWith(kw) ? 1 : 2;
    }

    /**
     * 竞赛库导入结果
     *
     * @param totalCount  文件中识别到的竞赛名称数（已按归一化去重）
     * @param insertCount 新增词条数
     * @param updateCount 更新词条数
     * @param schoolId    写入的学校 ID
     */
    /**
     * 竞赛库导入结果（统一入口内部使用）
     */
    private record CompetitionImportResponse(int totalCount, int insertCount, int updateCount, Long schoolId) {
    }

    /** 证书目录解析结果（归一化文本 → 展示文本） */
    private record CertificateRows(Map<String, String> certificates, Map<String, String> issuingUnits) {
    }

    /**
     * 证书目录导入结果
     */
    private record CertificateImportResponse(int totalCount, int insertCount, int updateCount,
                                             int issuingUnitCount, int issuingUnitInsertCount,
                                             int issuingUnitUpdateCount, Long schoolId) {
    }

    /**
     * 统一词库导入结果（竞赛库不包含发证单位字段，对应三项为 null）
     *
     * @param type                   实际识别的类型：competition / certificate
     * @param totalCount             识别到的词条数（已去重）
     * @param insertCount            新增词条数
     * @param updateCount            更新词条数
     * @param issuingUnitCount       发证单位识别数（仅证书目录）
     * @param issuingUnitInsertCount 发证单位新增数（仅证书目录）
     * @param issuingUnitUpdateCount 发证单位更新数（仅证书目录）
     * @param schoolId               写入的学校 ID
     */
    public record LibraryImportResponse(String type, int totalCount, int insertCount, int updateCount,
                                        Integer issuingUnitCount, Integer issuingUnitInsertCount,
                                        Integer issuingUnitUpdateCount, Long schoolId) {
    }
}
