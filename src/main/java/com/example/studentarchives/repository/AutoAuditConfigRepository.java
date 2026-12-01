package com.example.studentarchives.repository;

import com.example.studentarchives.entity.approval.AutoAuditConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 自动审核总开关 Repository（对应表 auto_audit_configs）
 * <p>
 * 实体上的 {@code @SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)} 生效，
 * 查询结果自动过滤已软删除记录。
 */
@Repository
public interface AutoAuditConfigRepository extends JpaRepository<AutoAuditConfig, Long> {

    /** 查询某学校的自动审核开关配置 */
    Optional<AutoAuditConfig> findBySchoolId(Long schoolId);
}
