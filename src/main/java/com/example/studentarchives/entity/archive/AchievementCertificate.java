package com.example.studentarchives.entity.archive;

import com.example.studentarchives.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDate;

/**
 * 成果墙证书实体（achievement_certificates）
 * <p>
 * 成果墙是独立的证书集合，不与 archives 共用记录：学生手动上传证书入墙，
 * 申报时在「佐证资料」处点「从成果墙选择」带出证书信息与文件。
 */
@Getter
@Setter
@Entity
@Table(name = "achievement_certificates")
@SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)
public class AchievementCertificate extends BaseEntity {

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "category", nullable = false, length = 32)
    private String category;

    @Column(name = "event_at")
    private LocalDate eventAt;

    @Column(name = "semester_id")
    private Long semesterId;

    @Column(name = "issuer", length = 200)
    private String issuer;

    @Column(name = "certificate_no", length = 100)
    private String certificateNo;

    @Column(name = "award_level", length = 50)
    private String awardLevel;

    @Column(name = "participant_role", length = 50)
    private String participantRole;
}
