package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.entity.foundation.Dictionary;
import com.example.studentarchives.entity.org.Clazz;
import com.example.studentarchives.entity.org.College;
import com.example.studentarchives.entity.org.Major;
import com.example.studentarchives.entity.user.RoleScope;
import com.example.studentarchives.entity.user.StudentProfile;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.ClazzRepository;
import com.example.studentarchives.repository.CollegeRepository;
import com.example.studentarchives.repository.DictionaryRepository;
import com.example.studentarchives.repository.MajorRepository;
import com.example.studentarchives.repository.RoleScopeRepository;
import com.example.studentarchives.repository.StudentProfileRepository;
import com.example.studentarchives.service.common.AdminAuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 教师端 {@code role_scopes} 范围校验器（《教师端接口文档》十六、已复用模块）
 * <p>
 * 学生管理 / 统计看板 / 评分重算三个教师端模块共用同一套范围口径，收敛在本组件：
 * 仅启用状态（status=1）且生效期内（valid_from / valid_until）的授权记录生效。规则：
 * <ul>
 *   <li>学校级授权（scopeType=1，scopeId=学校）：覆盖校内全部范围；</li>
 *   <li>学院(2)/专业(3)/班级(4)：按同类型 scopeId 严格匹配；</li>
 *   <li>年级(6)：scopeId 指向 grade 字典项（dict_type=grade），按 dict_code 精确匹配
 *       {@code classes.grade}（如 "2024级"），并限定在本校班级内，不做全校放行。</li>
 * </ul>
 * admin 角色绕过范围校验（由调用方 {@code AdminAuthService#requireAdminOrPermission} 先行放行）。
 * 越权统一返回 20005 无访问权限。
 */
@Component
@RequiredArgsConstructor
public class TeacherScopeValidator {

    /** 范围类型：1=学校 2=学院 3=专业 4=班级 6=年级 */
    private static final int SCOPE_SCHOOL = 1;
    private static final int SCOPE_COLLEGE = 2;
    private static final int SCOPE_MAJOR = 3;
    private static final int SCOPE_CLASS = 4;
    private static final int SCOPE_GRADE = 6;

    /** 年级字典类型：scope_type=6 时 scope_id 指向该类型字典项的主键 */
    private static final String GRADE_DICT_TYPE = "grade";

    private final AdminAuthService adminAuthService;
    private final RoleScopeRepository roleScopeRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final ClazzRepository clazzRepository;
    private final MajorRepository majorRepository;
    private final CollegeRepository collegeRepository;
    private final DictionaryRepository dictionaryRepository;

    /**
     * 校验教师授权范围内是否存在指定学生（studentId），越权返回 20005。
     * <p>
     * 学生归属通过 student_profiles.class_id → classes.major_id → majors.college_id
     * 解析组织链，与教师 role_scopes 按 学校/学院/专业/班级/年级 匹配。
     *
     * @param teacherId 当前教师用户 ID
     * @param studentId 目标学生用户 ID
     * @param schoolId  操作人所属学校 ID
     */
    public void ensureStudentInScope(Long teacherId, Long studentId, Long schoolId) {
        if (isAdmin(teacherId)) {
            return;
        }
        StudentContext ctx = resolveStudentContext(studentId);
        List<RoleScope> scopes = effectiveScopes(teacherId);
        for (RoleScope s : scopes) {
            if (s.getScopeType() == null || s.getScopeId() == null) {
                continue;
            }
            // 学校级授权：scopeId 匹配学校即覆盖校内全部学生
            if (Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId)) {
                return;
            }
            // 年级：授权年级与该学生所在班级的 grade 精确匹配，且学生必须属于当前学校
            if (Objects.equals(s.getScopeType(), SCOPE_GRADE) && ctx.classGrade() != null
                    && Objects.equals(ctx.schoolId(), schoolId)
                    && Objects.equals(resolveGradeText(s.getScopeId()), ctx.classGrade())) {
                return;
            }
            // 班级
            if (Objects.equals(s.getScopeType(), SCOPE_CLASS) && ctx.classId() != null
                    && Objects.equals(s.getScopeId(), ctx.classId())) {
                return;
            }
            // 专业
            if (Objects.equals(s.getScopeType(), SCOPE_MAJOR) && ctx.majorId() != null
                    && Objects.equals(s.getScopeId(), ctx.majorId())) {
                return;
            }
            // 学院
            if (Objects.equals(s.getScopeType(), SCOPE_COLLEGE) && ctx.collegeId() != null
                    && Objects.equals(s.getScopeId(), ctx.collegeId())) {
                return;
            }
        }
        throw new BusinessException(ResultCode.ACCESS_DENIED, "无访问权限");
    }

    /**
     * 校验指定组织范围（scopeType / scopeId）在教师授权范围内，越权返回 20005。
     * <p>
     * scopeType=2/3/4 按同类型 scopeId 严格匹配；6（年级）在 scopeId 有值时按授权 scopeId
     * 严格匹配，scopeId 为空（仅传 grade 字符串）时由 {@link #ensureGradeInScope} 校验。
     * scopeType 为空视为不限定（调用方自行决定默认范围）。
     *
     * @param teacherId 当前教师用户 ID
     * @param scopeType 范围类型：1/2/3/4/6
     * @param scopeId   范围 ID（scopeType=1 时为学校 ID）
     * @param schoolId  操作人所属学校 ID
     */
    public void ensureOrgInScope(Long teacherId, Integer scopeType, Long scopeId, Long schoolId) {
        if (scopeType == null) {
            return;
        }
        if (isAdmin(teacherId)) {
            return;
        }
        List<RoleScope> scopes = effectiveScopes(teacherId);
        if (Objects.equals(scopeType, SCOPE_GRADE)) {
            // 未指定具体年级（仅传 grade 字符串）时，由 ensureGradeInScope 做字符串级校验
            if (scopeId == null || scopeId <= 0) {
                return;
            }
            boolean matched = scopes.stream().anyMatch(s ->
                    Objects.equals(s.getScopeType(), SCOPE_GRADE)
                            && Objects.equals(s.getScopeId(), scopeId));
            if (matched) {
                return;
            }
            throw new BusinessException(ResultCode.ACCESS_DENIED, "无访问权限");
        }
        for (RoleScope s : scopes) {
            if (s.getScopeType() == null || s.getScopeId() == null) {
                continue;
            }
            if (Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId)) {
                return;
            }
            if ((Objects.equals(s.getScopeType(), SCOPE_COLLEGE)
                    || Objects.equals(s.getScopeType(), SCOPE_MAJOR)
                    || Objects.equals(s.getScopeType(), SCOPE_CLASS))
                    && Objects.equals(s.getScopeType(), scopeType)
                    && Objects.equals(s.getScopeId(), scopeId)) {
                return;
            }
        }
        throw new BusinessException(ResultCode.ACCESS_DENIED, "无访问权限");
    }

    /**
     * 校验教师持有学校级授权（或 admin），用于学期级评分重算等全校范围操作。
     */
    public void ensureSchoolScope(Long teacherId, Long schoolId) {
        if (isAdmin(teacherId)) {
            return;
        }
        boolean schoolLevel = effectiveScopes(teacherId).stream()
                .anyMatch(s -> Objects.equals(s.getScopeType(), SCOPE_SCHOOL)
                        && Objects.equals(s.getScopeId(), schoolId));
        if (!schoolLevel) {
            throw new BusinessException(ResultCode.ACCESS_DENIED, "无访问权限");
        }
    }

    /**
     * 返回教师某组织维度下授权的全部 scopeId 集合。
     * <p>
     * 返回 {@code null} 表示学校级授权覆盖全部范围（不限定）；返回空集合表示无任何授权。
     * 用于热力图等行维度过滤：调用方仅展示授权范围内的组织行。
     *
     * @param teacherId 当前教师用户 ID
     * @param orgType   组织维度：2=学院 3=专业 4=班级
     * @param schoolId  操作人所属学校 ID
     * @return 授权 orgId 集合；null=全部（学校级授权）
     */
    public Set<Long> authorizedOrgIds(Long teacherId, Integer orgType, Long schoolId) {
        if (isAdmin(teacherId)) {
            return null;
        }
        List<RoleScope> scopes = effectiveScopes(teacherId);
        if (scopes.isEmpty()) {
            return Set.of();
        }
        boolean schoolLevel = scopes.stream().anyMatch(s ->
                Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId));
        if (schoolLevel) {
            return null;
        }
        if (orgType == null) {
            return Set.of();
        }
        return scopes.stream()
                .filter(s -> Objects.equals(s.getScopeType(), orgType) && s.getScopeId() != null)
                .map(RoleScope::getScopeId)
                .collect(Collectors.toSet());
    }

    /**
     * 返回教师在授权范围内的全部学生 userId 集合。
     * <p>
     * 用于教师端列表/汇总按 {@code role_scopes} 限定可见学生：
     * 返回 {@code null} 表示不限制（admin 或学校级授权，覆盖全校）；
     * 返回空集合表示无任何授权；否则为各条生效授权的学生并集。
     * 口径与 {@code ensureStudentInScope} 一致：学院/专业/班级按组织链展开，
     * 年级按 {@code classes.grade} 精确匹配并限定本校。
     *
     * @param teacherId 当前教师用户 ID
     * @param schoolId  操作人所属学校 ID
     * @return 授权学生 userId 集合；null=不限（全校）
     */
    public Set<Long> authorizedStudentIds(Long teacherId, Long schoolId) {
        if (isAdmin(teacherId)) {
            return null;
        }
        List<RoleScope> scopes = effectiveScopes(teacherId);
        if (scopes.isEmpty()) {
            return Set.of();
        }
        boolean schoolLevel = scopes.stream().anyMatch(s ->
                Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId));
        if (schoolLevel) {
            return null;
        }
        Set<Long> result = new LinkedHashSet<>();
        for (RoleScope s : scopes) {
            if (s.getScopeType() == null || s.getScopeId() == null) {
                continue;
            }
            if (Objects.equals(s.getScopeType(), SCOPE_GRADE)) {
                result.addAll(gradeStudentIds(resolveGradeText(s.getScopeId()), schoolId));
                continue;
            }
            result.addAll(scopeStudentIds(s.getScopeType(), s.getScopeId(), schoolId));
        }
        return result;
    }

    /**
     * 返回教师在授权范围内可触达的全部班级 ID（班级批量通知选择器使用）。
     * <p>
     * 口径与 {@link #authorizedStudentIds} 一致：admin / 学校级授权返回本校全部班级；
     * 学院 / 专业 / 班级按 scopeId 展开；年级按 {@code classes.grade} 匹配。
     * 结果统一与本校班级集合求交，避免跨校串数据。
     *
     * @param teacherId 当前教师用户 ID
     * @param schoolId  操作人所属学校 ID
     * @return 可触达班级 ID 集合；空集合表示无任何授权
     */
    public Set<Long> authorizedClassIds(Long teacherId, Long schoolId) {
        Set<Long> schoolClassIds = allClassIdsOfSchool(schoolId);
        if (isAdmin(teacherId)) {
            return schoolClassIds;
        }
        List<RoleScope> scopes = effectiveScopes(teacherId);
        if (scopes.isEmpty()) {
            return Set.of();
        }
        boolean schoolLevel = scopes.stream().anyMatch(s ->
                Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId));
        if (schoolLevel) {
            return schoolClassIds;
        }
        Set<Long> result = new LinkedHashSet<>();
        for (RoleScope s : scopes) {
            if (s.getScopeType() == null || s.getScopeId() == null) {
                continue;
            }
            switch (s.getScopeType()) {
                case SCOPE_GRADE -> result.addAll(
                        resolveGradeClassIds(resolveGradeText(s.getScopeId()), schoolId));
                case SCOPE_COLLEGE -> {
                    List<Long> majorIds = majorRepository.findByCollegeIdIn(List.of(s.getScopeId())).stream()
                            .map(Major::getId).toList();
                    if (!majorIds.isEmpty()) {
                        result.addAll(clazzRepository.findByMajorIdIn(majorIds).stream()
                                .map(Clazz::getId).toList());
                    }
                }
                case SCOPE_MAJOR -> result.addAll(clazzRepository.findByMajorId(s.getScopeId()).stream()
                        .map(Clazz::getId).toList());
                case SCOPE_CLASS -> result.add(s.getScopeId());
                default -> {
                    // 其他范围类型不展开为班级
                }
            }
        }
        result.retainAll(schoolClassIds);
        return result;
    }

    /**
     * 返回本校全部班级 ID（经 学院 → 专业 → 班级 链路限定，避免跨校）。
     *
     * @param schoolId 学校 ID
     * @return 班级 ID 集合
     */
    public Set<Long> allClassIdsOfSchool(Long schoolId) {
        if (schoolId == null) {
            return Set.of();
        }
        List<Long> collegeIds = collegeRepository.findBySchoolId(schoolId).stream()
                .map(College::getId).toList();
        if (collegeIds.isEmpty()) {
            return Set.of();
        }
        List<Long> majorIds = majorRepository.findByCollegeIdIn(collegeIds).stream()
                .map(Major::getId).toList();
        if (majorIds.isEmpty()) {
            return Set.of();
        }
        return clazzRepository.findByMajorIdIn(majorIds).stream()
                .map(Clazz::getId)
                .collect(Collectors.toSet());
    }

    /**
     * 校验请求年级在教师授权年级内：管理员/学校级授权放行，否则必须命中某条年级授权。
     *
     * @param teacherId 当前教师用户 ID
     * @param grade     请求年级文本（如 {@code 2024级}）
     * @param schoolId  操作人所属学校 ID
     */
    public void ensureGradeInScope(Long teacherId, String grade, Long schoolId) {
        if (isAdmin(teacherId)) {
            return;
        }
        if (grade == null || grade.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "年级不能为空");
        }
        List<RoleScope> scopes = effectiveScopes(teacherId);
        boolean schoolLevel = scopes.stream().anyMatch(s ->
                Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId));
        if (schoolLevel) {
            return;
        }
        Set<String> authorizedGrades = authorizedGradeTexts(teacherId, schoolId);
        if (authorizedGrades != null && authorizedGrades.contains(grade.trim())) {
            return;
        }
        throw new BusinessException(ResultCode.ACCESS_DENIED, "无访问权限");
    }

    /**
     * 返回教师年级授权的年级文本集合。
     *
     * @param teacherId 当前教师用户 ID
     * @param schoolId  操作人所属学校 ID
     * @return null=不限制（管理员/学校级授权）；空集合=无年级授权
     */
    public Set<String> authorizedGradeTexts(Long teacherId, Long schoolId) {
        if (isAdmin(teacherId)) {
            return null;
        }
        List<RoleScope> scopes = effectiveScopes(teacherId);
        boolean schoolLevel = scopes.stream().anyMatch(s ->
                Objects.equals(s.getScopeType(), SCOPE_SCHOOL) && Objects.equals(s.getScopeId(), schoolId));
        if (schoolLevel) {
            return null;
        }
        return scopes.stream()
                .filter(s -> Objects.equals(s.getScopeType(), SCOPE_GRADE) && s.getScopeId() != null)
                .map(s -> resolveGradeText(s.getScopeId()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /**
     * 解析单条授权范围下的学生 userId 集合（1=学校 2=学院 3=专业 4=班级 6=年级）。
     * 学校级按 schoolId 取全校；年级按 scopeId 解析为年级文本后匹配本校班级。
     */
    public Set<Long> scopeStudentIds(Integer scopeType, Long scopeId, Long schoolId) {
        if (scopeType == null || scopeId == null) {
            return Set.of();
        }
        if (Objects.equals(scopeType, SCOPE_SCHOOL)) {
            return studentProfileRepository.findBySchoolId(schoolId).stream()
                    .map(StudentProfile::getUserId)
                    .collect(Collectors.toSet());
        }
        if (Objects.equals(scopeType, SCOPE_GRADE)) {
            return gradeStudentIds(resolveGradeText(scopeId), schoolId);
        }
        List<Long> classIds;
        switch (scopeType) {
            case SCOPE_COLLEGE -> {
                List<Long> majorIds = majorRepository.findByCollegeIdIn(List.of(scopeId)).stream()
                        .map(Major::getId).toList();
                classIds = majorIds.isEmpty() ? List.of()
                        : clazzRepository.findByMajorIdIn(majorIds).stream().map(Clazz::getId).toList();
            }
            case SCOPE_MAJOR -> classIds = clazzRepository.findByMajorId(scopeId).stream()
                    .map(Clazz::getId).toList();
            case SCOPE_CLASS -> classIds = List.of(scopeId);
            default -> classIds = List.of();
        }
        if (classIds.isEmpty()) {
            return Set.of();
        }
        return studentProfileRepository.findByClassIdIn(classIds).stream()
                .map(StudentProfile::getUserId)
                .collect(Collectors.toSet());
    }

    /** 解析年级文本（如 "2024级"）在本校对应的学生 userId 集合 */
    public Set<Long> gradeStudentIds(String grade, Long schoolId) {
        Set<Long> classIds = resolveGradeClassIds(grade, schoolId);
        if (classIds.isEmpty()) {
            return Set.of();
        }
        return studentProfileRepository.findByClassIdIn(classIds).stream()
                .map(StudentProfile::getUserId)
                .collect(Collectors.toSet());
    }

    /**
     * 解析年级授权 scopeId → {@code classes.grade} 文本。
     * <p>
     * 口径：scopeId 指向 {@code dictionaries} 中 dict_type=grade 的主键，dict_code 即年级文本
     * （如 "2024级"，见 sql/seed_grade_dict.sql）。兼容历史数据：字典未命中时按
     * “年份数字 → N级” 兜底（如 scopeId=2024 → "2024级"）。
     */
    public String resolveGradeText(Long scopeId) {
        if (scopeId == null) {
            return null;
        }
        Dictionary dict = dictionaryRepository.findById(scopeId).orElse(null);
        if (dict != null && GRADE_DICT_TYPE.equals(dict.getDictType())
                && Integer.valueOf(1).equals(dict.getStatus())) {
            return dict.getDictCode();
        }
        return scopeId + "级";
    }

    /** 解析年级文本在本校对应的班级 id 集合（经 major → college → school 限定，避免跨校串数据） */
    public Set<Long> resolveGradeClassIds(String grade, Long schoolId) {
        if (grade == null || grade.isBlank() || schoolId == null) {
            return Set.of();
        }
        List<Long> collegeIds = collegeRepository.findBySchoolId(schoolId).stream()
                .map(College::getId).toList();
        if (collegeIds.isEmpty()) {
            return Set.of();
        }
        List<Long> majorIds = majorRepository.findByCollegeIdIn(collegeIds).stream()
                .map(Major::getId).toList();
        if (majorIds.isEmpty()) {
            return Set.of();
        }
        return clazzRepository.findByGrade(grade.trim()).stream()
                .filter(c -> c.getMajorId() != null && majorIds.contains(c.getMajorId()))
                .map(Clazz::getId)
                .collect(Collectors.toSet());
    }

    /** 教师生效中的授权范围快照（status=1 + 生效期内） */
    public List<RoleScope> effectiveScopes(Long teacherId) {
        List<RoleScope> scopes = roleScopeRepository.findByUserIdAndStatus(teacherId, 1);
        LocalDate today = LocalDate.now();
        return scopes.stream().filter(s -> isInEffect(s, today)).collect(Collectors.toList());
    }

    /** 解析学生归属组织链（班级 → 专业 → 学院 → 班级年级） */
    public StudentContext resolveStudentContext(Long studentId) {
        StudentProfile sp = studentProfileRepository.findByUserId(studentId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "学生不存在"));
        Long classId = sp.getClassId();
        Clazz clazz = classId != null ? clazzRepository.findById(classId).orElse(null) : null;
        Long majorId = clazz != null ? clazz.getMajorId() : null;
        Major major = majorId != null ? majorRepository.findById(majorId).orElse(null) : null;
        Long collegeId = major != null ? major.getCollegeId() : null;
        College college = collegeId != null ? collegeRepository.findById(collegeId).orElse(null) : null;
        return new StudentContext(classId, majorId, collegeId,
                college != null ? college.getSchoolId() : null,
                clazz != null ? clazz.getGrade() : null);
    }

    /** 学生组织归属上下文 */
    public record StudentContext(Long classId, Long majorId, Long collegeId, Long schoolId, String classGrade) {
    }

    private boolean isAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        AdminAuthService.OperatorRole role = adminAuthService.resolveOperatorRole(userId);
        return role != null && role.isAdmin();
    }

    /** 授权生效期校验：valid_from / valid_until 未设置视为永久有效 */
    private boolean isInEffect(RoleScope scope, LocalDate today) {
        if (scope.getValidFrom() != null && today.isBefore(scope.getValidFrom())) {
            return false;
        }
        if (scope.getValidUntil() != null && today.isAfter(scope.getValidUntil())) {
            return false;
        }
        return true;
    }
}
