package com.example.studentarchives.dto.Fmy.autoaudit.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 自动审核可选项（响应）：管理端开关下的申报类型勾选列表
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutoAuditOptionItem {

    /** 业务类型：Archive/AwardApplication/CareerPlan */
    private String businessType;

    /** 业务类型中文名 */
    private String businessTypeLabel;

    /** 档案类型/奖项类型编码，CareerPlan 为 null */
    private String businessSubType;

    /** 申报类型中文名 */
    private String typeLabel;

    /** 当前是否已勾选免审 */
    private Boolean selected;
}
