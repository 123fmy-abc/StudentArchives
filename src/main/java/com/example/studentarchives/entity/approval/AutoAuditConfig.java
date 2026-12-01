package com.example.studentarchives.entity.approval;

import com.example.studentarchives.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

/**
 * 自动审核总开关（对应表 auto_audit_configs，每所学校一条）
 * <p>
 * 开关开启后，{@link AutoAuditItem} 中勾选的申报类型在学生提交时自动通过，不生成待审核任务；
 * 未勾选的类型仍按审批流生成待办。{@code createdBy} 记录开启配置的管理员，
 * 自动审核产生的审核记录以该作者（或其校级管理员）作为审核人，便于审核历史追溯。
 */
@Getter
@Setter
@Entity
@Table(name = "auto_audit_configs")
@SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)
public class AutoAuditConfig extends BaseEntity {

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    /** 0=关闭 1=开启 */
    @Column(name = "enabled", nullable = false, columnDefinition = "TINYINT")
    private Integer enabled;

    @Column(name = "created_by", nullable = false)
    private Long createdBy;
}
