package com.example.studentarchives.dto.Fmy.autoaudit.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 自动审核配置响应（GET/PUT /admin/auto-audit-config）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutoAuditConfigResponse {

    /** 自动审核总开关：0=关闭 1=开启 */
    private Integer enabled;

    /** 已勾选免审的申报类型 */
    private List<AutoAuditItemResponse> items;

    /** 全部可选项（含选中标记），前端无需硬编码类型 */
    private List<AutoAuditOptionItem> options;
}
