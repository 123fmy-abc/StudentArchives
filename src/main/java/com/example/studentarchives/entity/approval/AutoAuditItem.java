package com.example.studentarchives.entity.approval;

import com.example.studentarchives.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

/**
 * 自动审核免审类型（对应表 auto_audit_items）
 * <p>
 * 每条记录表示某学校开启免审的一个申报类型：{@code businessType} 为
 * Archive / AwardApplication / CareerPlan，{@code businessSubType} 为档案类型或奖项类型编码，
 * 职业生涯规划固定为 NULL。
 */
@Getter
@Setter
@Entity
@Table(name = "auto_audit_items")
@SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)
public class AutoAuditItem extends BaseEntity {

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "business_type", length = 100, nullable = false)
    private String businessType;

    @Column(name = "business_sub_type", length = 100)
    private String businessSubType;
}
