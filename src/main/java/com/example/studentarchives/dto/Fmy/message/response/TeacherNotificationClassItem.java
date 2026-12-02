package com.example.studentarchives.dto.Fmy.message.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 教师可发送通知的班级选项（GET /teacher/students/notification-classes）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeacherNotificationClassItem {

    /** 班级 ID */
    private Long classId;

    /** 班级名称 */
    private String className;

    /** 年级（如 2024级） */
    private String grade;

    /** 所属专业名称 */
    private String majorName;

    /** 班级学生人数（用于发送前预览收件规模） */
    private Integer studentCount;
}
