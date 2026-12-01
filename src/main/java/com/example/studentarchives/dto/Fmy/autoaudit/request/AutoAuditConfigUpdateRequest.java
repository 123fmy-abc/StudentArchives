package com.example.studentarchives.dto.Fmy.autoaudit.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 保存自动审核配置请求（PUT /admin/auto-audit-config）
 * <p>
 * 全量覆盖语义：{@code items} 即保存后开启免审的全部申报类型，未包含的类型恢复为需人工审核。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutoAuditConfigUpdateRequest {

    /** 自动审核总开关：0=关闭 1=开启 */
    @NotNull(message = "enabled 不能为空")
    private Integer enabled;

    /** 开启后免审的申报类型清单 */
    @Valid
    private List<AutoAuditItemRequest> items;
}
