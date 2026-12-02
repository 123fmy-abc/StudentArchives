package com.example.studentarchives.entity.message;

import com.example.studentarchives.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

/**
 * 教师班级批量通知发送记录。
 * <p>
 * 每次批量发送成功后落一条记录，用于教师侧「发送记录」查询与事后追溯：
 * 谁在什么时间、给哪个班、发了什么内容、实际触达多少人。
 */
@Getter
@Setter
@Entity
@Table(name = "teacher_notification_records")
@SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)
public class TeacherNotificationRecord extends BaseEntity {

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "teacher_id", nullable = false)
    private Long teacherId;

    @Column(name = "class_id", nullable = false)
    private Long classId;

    /** 发送时的班级名称快照，避免班级改名后记录失真 */
    @Column(name = "class_name", length = 100)
    private String className;

    @Column(name = "title", nullable = false, length = 100)
    private String title;

    @Lob
    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    /** 实际发送人数（已排除已毕业与停用账号） */
    @Column(name = "recipient_count", nullable = false)
    private Integer recipientCount;
}
