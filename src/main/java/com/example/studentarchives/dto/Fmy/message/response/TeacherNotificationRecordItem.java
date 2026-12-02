package com.example.studentarchives.dto.Fmy.message.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 教师班级批量通知发送记录项（GET /teacher/students/notifications/records）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeacherNotificationRecordItem {

    /** 记录 ID */
    private Long id;

    /** 目标班级 ID */
    private Long classId;

    /** 发送时的班级名称快照 */
    private String className;

    /** 通知标题 */
    private String title;

    /** 通知内容 */
    private String content;

    /** 实际发送人数 */
    private Integer recipientCount;

    /** 发送时间（ISO 8601） */
    private String createdAt;
}
