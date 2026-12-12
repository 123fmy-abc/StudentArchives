package com.example.studentarchives.dto.Lzw.achievement.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 证书详情响应（GET /achievements/{id}）
 * <p>
 * 成果墙是独立的证书集合；本响应既用于展示证书信息，也用于申报时带出字段：
 * {@code certificateId}/{@code evidenceFileIds}/{@code extra} 可直接与申报请求合并。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AchievementDetailResponse {

    /** 证书 ID（字符串，避免前端 bigint 精度问题） */
    private String id;

    private String title;

    private String category;

    private String categoryLabel;

    /** 获奖等级展示名（字典 label） */
    private String level;

    /** 颁发单位 */
    private String issuer;

    /** 证书编号 */
    private String certificateNo;

    /** 个人角色展示名（字典 label） */
    private String participantRole;

    /** 获得/颁发日期（yyyy-MM-dd） */
    private String eventAt;

    /** 学期信息，未关联学期时为 null */
    private SemesterInfo semester;

    private List<AttachmentInfo> attachments;

    /** 证书文件 ID（数值），可直接作为申报的 evidenceFileIds */
    private List<Long> evidenceFileIds;

    /**
     * 申报预填字段：key 与申报接口请求体字段名一致，value 为库中原始编码/原文。
     * 通用键：certificateName / obtainedTime / issuingUnit / certificateNo /
     * awardLevel / participantRole / semesterId / evidenceFileIds。
     */
    private Map<String, Object> extra;

    /** 详情补充字段：按「标签 - 值」展示 */
    private List<FieldInfo> fields;

    private String updatedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SemesterInfo {
        private String id;
        private String name;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AttachmentInfo {
        private String fileId;
        private String fileName;
        private String mimeType;
        private Long size;
        private String url;
        private String previewUrl;
        private String uploadedAt;
        private Boolean isPrimary;
        private Integer sortOrder;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FieldInfo {
        private String label;
        private String value;
    }
}
