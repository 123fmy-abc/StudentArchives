package com.example.studentarchives.dto.Fmy.autoaudit.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 已勾选免审的申报类型（响应）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutoAuditItemResponse {

    /** 业务类型：Archive/AwardApplication/CareerPlan */
    private String businessType;

    /** 业务类型中文名 */
    private String businessTypeLabel;

    /** 档案类型/奖项类型编码，CareerPlan 为 null */
    private String businessSubType;

    /** 申报类型中文名 */
    private String typeLabel;
}
