package com.example.studentarchives.dto.Fmy.message.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 教师向指定班级批量发送站内通知请求。
 */
@Data
public class TeacherBatchNotificationRequest {

    /** 目标班级 ID */
    @NotNull(message = "请选择班级")
    @Positive(message = "班级 ID 不合法")
    private Long classId;

    /** 通知标题 */
    @NotBlank(message = "通知标题不能为空")
    @Size(max = 100, message = "通知标题不能超过 100 个字符")
    private String title;

    /** 通知内容 */
    @NotBlank(message = "通知内容不能为空")
    @Size(max = 2000, message = "通知内容不能超过 2000 个字符")
    private String content;
}
