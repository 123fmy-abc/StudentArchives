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
    /** 竞赛库导入权限码（admin 角色直通，教师需被授予该权限码） */
    private static final String PERMISSION_COMPETITION_IMPORT = "competition:library:import";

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
                        SELECT TRIM(aa.title) AS term FROM award_applications aa
                        WHERE aa.deleted_at IS NULL AND aa.school_id = :schoolId
                          AND aa.status <> 0
                          AND aa.title IS NOT NULL AND TRIM(aa.title) <> ''
                          AND (:kw = '' OR aa.title LIKE CONCAT(:kw, '%'))
                        UNION ALL
                        SELECT atc.type_name FROM award_type_configs atc
                        WHERE atc.deleted_at IS NULL AND atc.school_id = :schoolId
                          AND atc.type_name IS NOT NULL AND TRIM(atc.type_name) <> ''
                          AND (:kw = '' OR atc.type_name LIKE CONCAT(:kw, '%'))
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
                        UNION ALL
                        SELECT TRIM(aa.issuing_unit) FROM award_applications aa
                        WHERE aa.deleted_at IS NULL AND aa.school_id = :schoolId
                          AND aa.status <> 0
                          AND aa.issuing_unit IS NOT NULL AND TRIM(aa.issuing_unit) <> ''
                          AND (:kw = '' OR aa.issuing_unit LIKE CONCAT(:kw, '%'))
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

    // ==================== 管理端：竞赛库导入 ====================

    /**
     * 管理员/教师导入本校竞赛库（仅识别「竞赛名称」一列）。
     * <p>
     * 文件优先按表头定位「竞赛名称」列；定位不到时按第一列读取并跳过序号等纯数字单元格。
     * 词条按归一化文本去重后写入 {@code suggestion_terms}（source=competition_library），
     * 已存在则刷新展示文本并启用。
     *
     * @param operatorId 当前操作人用户 ID
     * @param file       竞赛库文件（.xlsx / .csv）
     * @return 导入结果
     */
    @CacheEvict(cacheNames = "suggestions", allEntries = true)
    @Transactional
    public CompetitionImportResponse importCompetitionLibrary(Long operatorId, MultipartFile file) {
        adminAuthService.requireAdminOrPermission(operatorId, PERMISSION_COMPETITION_IMPORT);
        Long schoolId = adminAuthService.getOperatorSchoolId(operatorId);

        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "请上传竞赛库文件");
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
        // 归一化词条 → 展示词条（文件内先按归一化去重）
        Map<String, String> names = extractCompetitionNames(rows);
        if (names.isEmpty()) {
            throw new BusinessException(ResultCode.DATA_VALIDATION_FAILED,
                    "未识别到竞赛名称，请确认文件包含「竞赛名称」表头，或为仅含竞赛名称的单列清单");
        }

        int inserted = 0;
        int updated = 0;
        for (Map.Entry<String, String> entry : names.entrySet()) {
            String normalized = entry.getKey();
            String term = entry.getValue();
            Optional<SuggestionTerm> existing = termRepository
                    .findBySchoolIdAndCategoryAndNormalizedTerm(schoolId, CATEGORY_COMPETITION, normalized);
            if (existing.isPresent()) {
                SuggestionTerm target = existing.get();
                boolean changed = false;
                if (!term.equals(target.getTerm())) {
                    target.setTerm(term);
                    changed = true;
                }
                if (!SOURCE_COMPETITION_LIBRARY.equals(target.getSource())) {
                    target.setSource(SOURCE_COMPETITION_LIBRARY);
                    changed = true;
                }
                if (!Integer.valueOf(1).equals(target.getStatus())) {
                    target.setStatus(1);
                    changed = true;
                }
                if (changed) {
                    termRepository.save(target);
                    updated++;
                }
            } else {
                SuggestionTerm created = new SuggestionTerm();
                created.setSchoolId(schoolId);
                created.setCategory(CATEGORY_COMPETITION);
                created.setTerm(term);
                created.setNormalizedTerm(normalized);
                created.setSource(SOURCE_COMPETITION_LIBRARY);
                created.setUsageCount(0);
                created.setStatus(1);
                termRepository.save(created);
                inserted++;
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
    public record CompetitionImportResponse(int totalCount, int insertCount, int updateCount, Long schoolId) {
    }
}
