package com.example.studentarchives.dto.Fmy.autoaudit.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 自动审核免审类型项（请求）
 * <p>
 * {@code businessType} 取 Archive / AwardApplication / CareerPlan；
 * {@code businessSubType} 为档案类型或奖项类型编码，CareerPlan 不传。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutoAuditItemRequest {

    @NotBlank(message = "businessType 不能为空")
    @Size(max = 100, message = "businessType 长度不能超过100")
    private String businessType;

    @Size(max = 100, message = "businessSubType 长度不能超过100")
    private String businessSubType;
}
