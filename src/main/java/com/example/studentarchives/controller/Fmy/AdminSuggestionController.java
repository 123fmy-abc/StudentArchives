package com.example.studentarchives.controller.Fmy;

import com.example.studentarchives.annotation.AuditLog;
import com.example.studentarchives.common.ApiResult;
import com.example.studentarchives.service.Fmy.SuggestionService;
import com.example.studentarchives.service.Fmy.SuggestionService.CompetitionImportResponse;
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
 * 竞赛名称不再由数据库脚本种子导入，改由管理员上传本校竞赛库文件导入。
 * 权限：admin 角色或 competition:library:import 权限码，由 Service 层校验；数据按操作人所属学校隔离。
 */
@RestController
@RequestMapping("/admin/suggestions")
@RequiredArgsConstructor
public class AdminSuggestionController {

    private final SuggestionService suggestionService;

    // ==================== 竞赛库导入 ====================

    /**
     * 导入本校竞赛库
     * <p>
     * 上传 .xlsx / .csv 文件，仅识别「竞赛名称」一列（无表头时取第一列），
     * 按归一化文本去重后写入本校联想词条（source=competition_library）。
     *
     * @param operatorId 当前操作人用户 ID（admin 或具备 competition:library:import）
     * @param file       竞赛库文件
     * @return 导入结果（识别数 / 新增数 / 更新数）
     */
    @AuditLog(module = "suggestion", action = "import_competition", description = "导入竞赛名称联想库",
            logParams = false, logResult = true)
    @PostMapping("/competitions/import")
    public ApiResult<CompetitionImportResponse> importCompetitions(
            @AuthenticationPrincipal Long operatorId,
            @RequestParam("file") MultipartFile file) {
        return ApiResult.success("导入完成", suggestionService.importCompetitionLibrary(operatorId, file));
    }
}
