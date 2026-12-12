package com.example.studentarchives.dto.Lzw.achievement.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 成果墙列表项（GET /achievements 响应）
 * <p>
 * 一条记录 = 一张手动上传的证书，与申报记录（archives）无关。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AchievementListItemResponse {

    /** 证书 ID（字符串，避免前端 bigint 精度问题） */
    private String id;

    /** 证书名称 */
    private String title;

    /** 分类：honor / contest / practice / research / completion / other */
    private String category;

    /** 分类中文标签 */
    private String categoryLabel;

    /** 获奖等级展示名（字典 label） */
    private String level;

    /** 颁发单位 */
    private String issuer;

    /** 证书编号 */
    private String certificateNo;

    /** 获得/颁发日期（yyyy-MM-dd） */
    private String eventAt;

    /** 证书图片签名 URL（取第一张图片附件，无图片为 null） */
    private String thumbnailUrl;

    /** 附件数量 */
    private Integer fileCount;

    /** 最后更新时间（ISO 8601） */
    private String updatedAt;
}
