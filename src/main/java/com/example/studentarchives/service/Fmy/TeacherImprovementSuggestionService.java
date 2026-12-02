package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Fmy.weakness.request.TeacherImprovementSuggestionRequest;
import com.example.studentarchives.dto.Fmy.weakness.response.StudentImprovementSuggestionResponse;
import com.example.studentarchives.dto.Fmy.weakness.response.TeacherImprovementSuggestionResponse;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.entity.weakness.ImprovementSuggestion;
import com.example.studentarchives.entity.weakness.WeaknessAnalysis;
import com.example.studentarchives.enums.AISuggestionSourceEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.ImprovementSuggestionRepository;
import com.example.studentarchives.repository.UserRepository;
import com.example.studentarchives.repository.WeaknessAnalysisRepository;
import com.example.studentarchives.service.common.AdminAuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 教师端改进建议服务（《教师端接口文档》十、短板识别与改进建议模块）
 * <p>
 * 提供新增改进建议接口：教师对学生提出个性化改进建议，
 * 写入 improvement_suggestions 表（source=2 教师建议、teacher_id=当前教师、is_implemented=0）。
 * 数据范围校验复用 {@link TeacherScopeValidator}，越权返回 20005。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherImprovementSuggestionService {

    /** ISO 8601 带时区格式：2026-07-01T10:00:00+08:00 */
    private static final DateTimeFormatter ISO_WITH_ZONE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private final AdminAuthService adminAuthService;
    private final TeacherScopeValidator scopeValidator;
    private final ImprovementSuggestionRepository improvementSuggestionRepository;
    private final WeaknessAnalysisRepository weaknessAnalysisRepository;
    private final UserRepository userRepository;
    private final MessageProducer messageProducer;

    /**
     * 新增改进建议（POST /teacher/students/{studentId}/improvement-suggestions，教师端文档 10.1）
     * <p>
     * 校验目标学生在当前教师授权范围内（20005），随后写入改进建议。
     *
     * @param teacherId 当前登录教师用户 ID
     * @param studentId 目标学生用户 ID
     * @param request   建议内容
     * @return 建议 ID 与创建时间
     */
    @Transactional
    public TeacherImprovementSuggestionResponse addSuggestion(Long teacherId, Long studentId,
                                                              TeacherImprovementSuggestionRequest request) {
        Long schoolId = adminAuthService.getOperatorSchoolId(teacherId);
        scopeValidator.ensureStudentInScope(teacherId, studentId, schoolId);

        // 关联短板时必须属于该学生，避免把建议挂到他人的短板上
        if (request.getWeaknessId() != null) {
            WeaknessAnalysis weakness = weaknessAnalysisRepository.findById(request.getWeaknessId())
                    .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "短板不存在"));
            if (!Objects.equals(studentId, weakness.getUserId())) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "短板不属于该学生");
            }
        }

        ImprovementSuggestion suggestion = new ImprovementSuggestion();
        suggestion.setWeaknessId(request.getWeaknessId());
        suggestion.setUserId(studentId);
        suggestion.setSuggestionType(request.getSuggestionType());
        suggestion.setSuggestionContent(request.getContent());
        suggestion.setRelatedGoalId(request.getRelatedGoalId());
        suggestion.setSource(AISuggestionSourceEnum.TEACHER.getValue());
        suggestion.setTeacherId(teacherId);
        suggestion.setIsImplemented(0);
        suggestion = improvementSuggestionRepository.save(suggestion);

        // 站内提醒学生：不依赖学生主动打开 AI 建议页，避免建议实际「无法送达」
        String content = request.getContent();
        String snippet = content == null ? "" : (content.length() > 80 ? content.substring(0, 80) + "…" : content);
        messageProducer.privateMessage(studentId, teacherId, "收到教师改进建议", snippet,
                "improvement_suggestion", suggestion.getId(), null);

        return TeacherImprovementSuggestionResponse.builder()
                .suggestionId(suggestion.getId())
                .createdAt(toIso(suggestion.getCreatedAt()))
                .build();
    }

    /**
     * 学生端查看自己收到的教师建议（GET /profile/improvement-suggestions）。
     * <p>
     * 返回全部来源为「教师建议」的记录，包含未关联任何短板的建议，
     * 解决此类建议此前只能通过短板 AI 建议入口查看、无短板时学生完全不可见的问题。
     */
    @Transactional(readOnly = true)
    public List<StudentImprovementSuggestionResponse> listForStudent(Long studentId) {
        List<ImprovementSuggestion> suggestions = improvementSuggestionRepository
                .findByUserIdOrderByCreatedAtDesc(studentId).stream()
                .filter(s -> s.getSource() != null && s.getSource() == AISuggestionSourceEnum.TEACHER.getValue())
                .toList();
        if (suggestions.isEmpty()) {
            return Collections.emptyList();
        }

        Set<Long> teacherIds = suggestions.stream()
                .map(ImprovementSuggestion::getTeacherId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> teacherNames = teacherIds.isEmpty()
                ? Collections.emptyMap()
                : userRepository.findAllById(teacherIds).stream()
                        .collect(Collectors.toMap(User::getId, User::getName, (a, b) -> a));

        Set<Long> weaknessIds = suggestions.stream()
                .map(ImprovementSuggestion::getWeaknessId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, WeaknessAnalysis> weaknesses = weaknessIds.isEmpty()
                ? Collections.emptyMap()
                : weaknessAnalysisRepository.findAllById(weaknessIds).stream()
                        .collect(Collectors.toMap(WeaknessAnalysis::getId, Function.identity(), (a, b) -> a));

        return suggestions.stream().map(s -> {
            WeaknessAnalysis weakness = s.getWeaknessId() == null ? null : weaknesses.get(s.getWeaknessId());
            AISuggestionSourceEnum source = AISuggestionSourceEnum.of(s.getSource());
            return StudentImprovementSuggestionResponse.builder()
                    .id(s.getId())
                    .suggestionType(s.getSuggestionType())
                    .content(s.getSuggestionContent())
                    .source(s.getSource())
                    .sourceLabel(source.getLabel())
                    .teacherName(s.getTeacherId() == null ? null : teacherNames.get(s.getTeacherId()))
                    .weaknessId(s.getWeaknessId())
                    .weaknessType(weakness == null ? null : weakness.getWeaknessType())
                    .weaknessDesc(weakness == null ? null : weakness.getWeaknessDesc())
                    .relatedGoalId(s.getRelatedGoalId())
                    .isImplemented(s.getIsImplemented())
                    .createdAt(toIso(s.getCreatedAt()))
                    .build();
        }).toList();
    }

    /** LocalDateTime → ISO 8601 带时区字符串 */
    private String toIso(LocalDateTime dateTime) {
        return dateTime != null
                ? dateTime.atZone(ZoneId.systemDefault()).format(ISO_WITH_ZONE)
                : null;
    }
}
