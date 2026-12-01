package com.example.studentarchives.controller.Fmy;

import com.example.studentarchives.annotation.AuditLog;
import com.example.studentarchives.common.ApiResult;
import com.example.studentarchives.dto.Fmy.autoaudit.request.AutoAuditConfigUpdateRequest;
import com.example.studentarchives.dto.Fmy.autoaudit.response.AutoAuditConfigResponse;
import com.example.studentarchives.service.Fmy.AutoAuditConfigService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端自动审核（免审）配置控制器
 * <p>
 * 归属《管理端接口文档》六、审批流程配置模块：总开关开启后，勾选的申报类型提交即自动通过，
 * 未勾选的类型仍按审批流生成待审核任务。学校 ID 由 Service 从当前登录管理员解析。
 * 所有接口需 admin 角色或 approval:flow:manage 权限码，越权返回 20005；
 * 保存操作写入操作日志（module=auto_audit）。
 */
@Slf4j
@RestController
@RequestMapping("/admin/auto-audit-config")
@RequiredArgsConstructor
public class AdminAutoAuditConfigController {

    private final AutoAuditConfigService autoAuditConfigService;

    // ==================== 6.11 获取自动审核配置 ====================

    /**
     * 获取本校自动审核配置：总开关、已勾选免审类型与全部可选项
     *
     * @param userId 当前登录用户 ID
     * @return 自动审核配置
     */
    @GetMapping
    public ApiResult<AutoAuditConfigResponse> getConfig(@AuthenticationPrincipal Long userId) {
        return ApiResult.success(autoAuditConfigService.getConfig(userId));
    }

    // ==================== 6.12 保存自动审核配置 ====================

    /**
     * 保存本校自动审核配置（全量覆盖）
     * <p>
     * 开关开启时必须至少勾选一个申报类型；保存后立即对新的提交生效，不影响已生成的待审核任务。
     *
     * @param userId  当前登录用户 ID
     * @param request 保存请求
     * @return 保存后的配置
     */
    @AuditLog(module = "auto_audit", action = "update",
            description = "保存自动审核配置: enabled=#request.enabled", logResult = true)
    @PutMapping
    public ApiResult<AutoAuditConfigResponse> saveConfig(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody AutoAuditConfigUpdateRequest request) {
        return ApiResult.success("保存成功", autoAuditConfigService.saveConfig(userId, request));
    }
}
