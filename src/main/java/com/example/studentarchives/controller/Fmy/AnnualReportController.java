package com.example.studentarchives.controller.Fmy;

import com.example.studentarchives.common.ApiResult;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportGenerateRequest;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportListItem;
import com.example.studentarchives.service.Fmy.AnnualReportService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学生端年度成长总结报告控制器
 * <p>
 * 所有接口位于 {@code /profile/annual-reports} 下，需登录且仅能访问本人数据：
 * <ul>
 *   <li>GET  /profile/annual-reports          我的年度报告列表</li>
 *   <li>POST /profile/annual-reports          生成（或复用）年度报告</li>
 *   <li>GET  /profile/annual-reports/{year}   年度报告内容（含 Markdown 正文）</li>
 * </ul>
 * 报告正文由大模型直接输出 Markdown，后端仅负责生成与存储，样式渲染交由前端完成。
 */
@Slf4j
@RestController
@RequestMapping("/profile/annual-reports")
@RequiredArgsConstructor
public class AnnualReportController {

    private final AnnualReportService annualReportService;

    @GetMapping
    public ApiResult<List<AnnualReportListItem>> list(@AuthenticationPrincipal Long userId) {
        return ApiResult.success(annualReportService.list(userId));
    }

    @PostMapping
    public ApiResult<AnnualReportContent> generate(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody(required = false) AnnualReportGenerateRequest request) {
        AnnualReportGenerateRequest req = request == null ? new AnnualReportGenerateRequest() : request;
        AnnualReportContent content = annualReportService.generate(userId, req.getYear(), req.getForceRefresh());
        return ApiResult.success("年度成长报告已生成", content);
    }

    @GetMapping("/{year:[0-9]{4}}")
    public ApiResult<AnnualReportContent> detail(
            @AuthenticationPrincipal Long userId,
            @PathVariable Integer year) {
        return ApiResult.success(annualReportService.get(userId, year));
    }
}
