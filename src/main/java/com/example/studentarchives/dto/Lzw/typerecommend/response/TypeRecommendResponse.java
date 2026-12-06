package com.example.studentarchives.dto.Lzw.typerecommend.response;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 申报类型智能推荐响应
 */
@Data
@Builder
public class TypeRecommendResponse {

    /** 候选申报类型，按置信度倒序，最多 3 条 */
    private List<Candidate> candidates;

    /** 是否走了关键词兜底（AI 不可用或模型结果无效时为 true） */
    private boolean fallback;

    /** 结果提示文案 */
    private String tip;

    @Data
    @Builder
    public static class Candidate {

        /** 档案类型编码，对应 ArchiveTypeEnum */
        private String type;

        /** 类型中文名 */
        private String typeLabel;

        /** 匹配理由 */
        private String reason;

        /** 置信度 0~100 */
        private Integer confidence;
    }
}
