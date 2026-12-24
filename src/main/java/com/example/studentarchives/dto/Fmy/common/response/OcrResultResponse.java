package com.example.studentarchives.dto.Fmy.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 证书/佐证材料 OCR 识别响应 DTO
 * <p>
 * 仅返回从文件中识别出的建议值，供前端在「成果墙上传证书」与「申报上传佐证资料」
 * 场景回填表单；识别结果不会自动写入任何业务表，最终仍走原有保存/提交接口校验。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OcrResultResponse {

    /** 文件 ID（对应 file_uploads.id） */
    private Long fileId;

    /** 文件名 */
    private String fileName;

    /** 文件 MIME 类型 */
    private String mimeType;

    /** 是否识别出有效信息 */
    private boolean recognized;

    /**
     * 识别来源：
     * image（图片视觉识别）/ pdf_text（PDF 文本层抽取）/ pdf_render（扫描件 PDF 渲染首页后识别）
     */
    private String source;

    /** 实际使用的大模型名称 */
    private String modelName;

    /** 识别耗时（毫秒） */
    private Integer generationTimeMs;

    /** 识别出的建议字段（未识别到的字段为 null） */
    private OcrFields fields;

    /** 证书主要原文（截断返回，便于前端展示与人工核对） */
    private String rawText;

    /** 提示信息（识别失败原因、降级说明等，正常识别时为空数组） */
    @Builder.Default
    private List<String> warnings = new ArrayList<>();

    /**
     * OCR 建议字段：key 与成果墙证书请求体 / 申报预填字段保持一致，
     * 前端可直接映射到对应表单字段。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class OcrFields {

        /** 证书/奖项名称（对应成果墙 title、申报 certificateName） */
        private String certificateName;

        /** 颁发单位/主办单位（对应成果墙 issuer、申报 issuingUnit） */
        private String issuingUnit;

        /** 证书编号 */
        private String certificateNo;

        /** 获得日期（统一格式 yyyy-MM-dd，无法确定时为 null） */
        private String obtainedTime;

        /** 获奖等级识别原文（如「一等奖」），可直接展示给用户 */
        private String awardLevel;

        /** 获奖等级匹配到的字典 award_level 编码（如 first），未匹配时为 null */
        private String awardLevelCode;

        /** 本人角色识别原文（如「负责人」） */
        private String participantRole;

        /** 本人角色匹配到的字典 participant_role 编码（如 leader），未匹配时为 null */
        private String participantRoleCode;

        /** 获奖人/持证人姓名 */
        private String winnerName;

        /** 竞赛/活动名称 */
        private String competitionName;

        /** 作品/项目名称 */
        private String workName;
    }
}
