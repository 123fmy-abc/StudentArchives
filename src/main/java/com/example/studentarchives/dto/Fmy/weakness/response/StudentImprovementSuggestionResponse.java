package com.example.studentarchives.dto.Fmy.weakness.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 学生端改进建议列表项（GET /profile/improvement-suggestions）。
 * <p>
 * 用于让学生看到教师针对本人给出的全部建议，包括未关联具体短板的建议，
 * 避免建议只存在于教师端。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class StudentImprovementSuggestionResponse {

    /** 建议 ID（improvement_suggestions.id） */
    private Long id;

    /** 建议类型（如 ability / habit / method，可为空） */
    private String suggestionType;

    /** 建议内容 */
    private String content;

    /** 来源：1=AI生成 2=教师建议 */
    private Integer source;

    /** 来源中文标签 */
    private String sourceLabel;

    /** 提出建议的教师姓名 */
    private String teacherName;

    /** 关联短板 ID（可为空） */
    private Long weaknessId;

    /** 关联短板类型（可为空） */
    private String weaknessType;

    /** 关联短板描述（可为空） */
    private String weaknessDesc;

    /** 关联职业规划目标 ID（可为空） */
    private Long relatedGoalId;

    /** 是否已落实：0=未落实 1=已落实 */
    private Integer isImplemented;

    /** 创建时间（ISO 8601 带时区） */
    private String createdAt;
}
