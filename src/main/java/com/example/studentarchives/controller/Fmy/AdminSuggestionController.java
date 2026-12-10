package com.example.studentarchives.controller.Fmy;

import com.example.studentarchives.annotation.AuditLog;
import com.example.studentarchives.common.ApiResult;
import com.example.studentarchives.service.Fmy.SuggestionService;
import com.example.studentarchives.service.Fmy.SuggestionService.LibraryImportResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 管理端输入联想词库管理（Fmy）
 * <p>
 * 竞赛库、证书目录（含发证单位）不再由数据库脚本种子导入，改由管理员上传文件导入：
 * 统一入口为 POST /admin/suggestions/import，按表头自动识别类型，也可用 type 显式指定。
 * 权限：admin 角色，或 competition:library:import 权限码（竞赛库与证书目录共用），
 * 由 Service 层校验；数据按操作人所属学校隔离。
 */
@RestController
@RequestMapping("/admin/suggestions")
@RequiredArgsConstructor
public class AdminSuggestionController {

    private final SuggestionService suggestionService;

    // ==================== 词库导入 ====================

    /**
     * 统一导入本校输入联想词库（竞赛库 / 证书目录）
     * <p>
     * 上传 .xlsx / .csv 文件，按前 10 行表头自动识别：「竞赛名称」→ 竞赛库，
     * 「证书名称」→ 证书目录（同时提取「发证机构 / 发证单位」列作为发证单位词条）。
     * 两者同时出现时必须通过 type 显式指定。
     *
     * @param operatorId 当前操作人用户 ID
     * @param file       词库文件
     * @param type       可选，competition / certificate（兼容中文「竞赛」「证书」）
     * @return 导入结果
     */
    @AuditLog(module = "suggestion", action = "import_library", description = "导入输入联想词库",
            logParams = false, logResult = true)
    @PostMapping("/import")
    public ApiResult<LibraryImportResponse> importLibrary(
            @AuthenticationPrincipal Long operatorId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "type", required = false) String type) {
        return ApiResult.success("导入完成", suggestionService.importLibrary(operatorId, file, type));
    }
}
