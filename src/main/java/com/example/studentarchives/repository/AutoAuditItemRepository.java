package com.example.studentarchives.repository;

import com.example.studentarchives.entity.approval.AutoAuditItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 自动审核免审类型 Repository（对应表 auto_audit_items）
 * <p>
 * 实体上的 {@code @SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)} 生效，
 * 查询结果自动过滤已软删除记录。
 */
@Repository
public interface AutoAuditItemRepository extends JpaRepository<AutoAuditItem, Long> {

    /** 查询某学校已勾选的全部免审类型 */
    List<AutoAuditItem> findBySchoolId(Long schoolId);

    /**
     * 软删除某学校的全部免审类型（保存配置时全量覆盖打开）
     *
     * @return 受影响行数
     */
    @Modifying
    @Query(value = "UPDATE auto_audit_items SET deleted_at = :deletedAt "
            + "WHERE school_id = :schoolId AND deleted_at IS NULL", nativeQuery = true)
    int softDeleteBySchoolId(@Param("schoolId") Long schoolId, @Param("deletedAt") LocalDateTime deletedAt);
}
