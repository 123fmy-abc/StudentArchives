package com.example.studentarchives.entity.log;

import com.example.studentarchives.entity.BaseEntityNoUpdate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "audit_logs")
public class AuditLog extends BaseEntityNoUpdate {

    @Column(name = "auditable_type", length = 100, nullable = false)
    private String auditableType;

    @Column(name = "auditable_id", nullable = false)
    private Long auditableId;

    @Column(name = "auditor_id", nullable = false)
    private Long auditorId;

    @Column(name = "action", nullable = false)
    private Integer action;

    @Lob
    @Column(name = "comment", columnDefinition = "TEXT")
    private String comment;

    @Lob
    @Column(name = "revoke_reason", columnDefinition = "TEXT")
    private String revokeReason;

    @Column(name = "revoked_log_id")
    private Long revokedLogId;

    @Column(name = "version", nullable = false)
    private Integer version;

    @Column(name = "is_deletable", nullable = false, columnDefinition = "TINYINT")
    private Integer isDeletable;

    /** 审核动作发生时的申报详情快照（ActivityDetailResponse JSON），用于按当时版本回看 */
    @Lob
    @Column(name = "snapshot_json", columnDefinition = "LONGTEXT")
    private String snapshotJson;
}
