package com.example.studentarchives.dto.Fmy.message.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 班级批量通知发送结果（POST /teacher/students/notifications/batch）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeacherBatchNotificationResult {

    /** 目标班级 ID */
    private Long classId;

    /** 目标班级名称 */
    private String className;

    /** 实际发送人数 */
    private Integer recipientCount;
}
