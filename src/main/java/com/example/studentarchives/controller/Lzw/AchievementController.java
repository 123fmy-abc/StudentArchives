package com.example.studentarchives.controller.Lzw;

import com.example.studentarchives.common.ApiResult;
import com.example.studentarchives.dto.Lzw.achievement.request.AchievementSaveRequest;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementDetailResponse;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementDownloadTicketResponse;
import com.example.studentarchives.dto.Lzw.achievement.response.AchievementListResponse;
import com.example.studentarchives.service.Lzw.AchievementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * 成果墙控制器
 * <p>
 * 成果墙是学生手动上传的证书集合（独立表 achievement_certificates），不展示申报记录。
 * 申报时从成果墙选择证书，凭详情返回的 certificateId/extra/evidenceFileIds 带出信息；
 * 一条证书最多用于一条申报。
 */
@Slf4j
@RestController
@RequestMapping("/achievements")
@RequiredArgsConstructor
public class AchievementController {

    private final AchievementService achievementService;

    /**
     * 成果墙列表（仅手动上传的证书）
     *
     * @param category   honor / contest / practice / research / completion / other，all 或不传表示全部
     * @param semesterId 学期 ID
     * @param keyword    证书名称关键词
     * @param sort       date_desc（默认）/ date_asc / updated_desc
     */
    @GetMapping
    public ApiResult<AchievementListResponse> list(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Long semesterId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(name = "per_page", defaultValue = "8") int perPage,
            @AuthenticationPrincipal Long userId) {
        return ApiResult.success(achievementService.list(
                category, semesterId, keyword, sort, page, perPage, userId));
    }

    /**
     * 手动上传证书入墙
     * <p>
     * 最低要求：证书名称 + 至少 1 份证书文件；只写证书集合，不创建申报记录。
     */
    @PostMapping
    public ApiResult<AchievementDetailResponse> create(
            @RequestBody AchievementSaveRequest body,
            @AuthenticationPrincipal Long userId) {
        return ApiResult.success("已加入成果墙", achievementService.create(body, userId));
    }

    /**
     * 证书详情（含申报预填字段 extra / evidenceFileIds）
     */
    @GetMapping("/{id}")
    public ApiResult<AchievementDetailResponse> detail(
            @PathVariable String id,
            @AuthenticationPrincipal Long userId) {
        return ApiResult.success(achievementService.detail(id, userId));
    }

    /**
     * 编辑证书（已用于申报的证书不可修改，字段补丁语义）
     */
    @PutMapping("/{id}")
    public ApiResult<AchievementDetailResponse> update(
            @PathVariable String id,
            @RequestBody AchievementSaveRequest body,
            @AuthenticationPrincipal Long userId) {
        return ApiResult.success("已保存", achievementService.update(id, body, userId));
    }

    /**
     * 证书附件下载凭证（短时效签名地址）
     */
    @GetMapping("/{id}/files/{fileId}/download")
    public ApiResult<AchievementDownloadTicketResponse> download(
            @PathVariable String id,
            @PathVariable String fileId,
            @AuthenticationPrincipal Long userId) {
        return ApiResult.success(achievementService.downloadTicket(id, fileId, userId));
    }
}
