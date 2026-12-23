package com.example.studentarchives.entity.report;

import com.example.studentarchives.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDateTime;

/**
 * 学生年度成长总结报告（对应表 annual_growth_reports）
 * <p>
 * 每名学生每个自然年保留一份报告：结构化内容存 report_json，
 * 大模型直接输出的 Markdown 正文存 markdown 列，返回前端后由前端渲染样式。
 */
@Getter
@Setter
@Entity
@Table(name = "annual_growth_reports")
@SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)
public class AnnualGrowthReport extends BaseEntity {

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "report_year", nullable = false)
    private Integer reportYear;

    /** 1=已完成 0=生成中 2=生成失败 */
    @Column(name = "status", nullable = false, columnDefinition = "TINYINT")
    private Integer status = 1;

    @Column(name = "snapshot_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String snapshotHash;

    @Column(name = "report_json", nullable = false, columnDefinition = "JSON")
    private String reportJson;

    @Lob
    @Column(name = "markdown", columnDefinition = "LONGTEXT")
    private String markdown;

    @Column(name = "ai_generated", nullable = false)
    private Boolean aiGenerated = Boolean.FALSE;

    @Column(name = "ai_model", length = 100)
    private String aiModel;

    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;
}
