package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent.*;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportListItem;
import com.example.studentarchives.entity.report.AnnualGrowthReport;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.AnnualGrowthReportRepository;
import com.example.studentarchives.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 年度成长总结报告核心服务
 * <p>
 * 编排：数据采集清洗 → AI 生成 Markdown → 落库 → 返回给前端渲染。
 * 同一学生同一年份仅保留一份报告；年度数据快照未变化时直接复用，forceRefresh=true 才重新调用大模型。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnualReportService {

    private static final DateTimeFormatter ISO_WITH_ZONE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private final AnnualGrowthReportRepository reportRepository;
    private final UserRepository userRepository;
    private final AnnualReportDataCollector dataCollector;
    private final AnnualReportNarrativeService narrativeService;
    private final ObjectMapper objectMapper;

    // ==================== 生成 / 查询 ====================

    public AnnualReportContent generate(Long userId, Integer year, Boolean forceRefresh) {
        int targetYear = year == null ? Year.now().getValue() : year;
        if (targetYear < 2000 || targetYear > 2100) {
            throw new BusinessException(ResultCode.PARAM_OUT_OF_RANGE, "报告年份需在 2000-2100 之间");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "用户不存在"));
        AnnualReportDataCollector.CollectResult collected = dataCollector.collect(userId, targetYear);
        AnnualReportContent content = collected.content();
        AnnualGrowthReport existing = reportRepository.findByUserIdAndReportYear(userId, targetYear).orElse(null);

        boolean force = Boolean.TRUE.equals(forceRefresh);
        if (existing != null && Integer.valueOf(1).equals(existing.getStatus())
                && collected.snapshotHash().equals(existing.getSnapshotHash()) && !force) {
            return toView(existing);
        }

        // AI 直接生成 Markdown 正文（AI 失败自动降级为规则 Markdown）
        AnnualReportNarrativeService.MarkdownResult markdownResult = narrativeService.generateMarkdown(content);
        content.setMarkdown(markdownResult.markdown());
        content.setGeneratedAt(LocalDateTime.now().atZone(ZoneId.systemDefault()).format(ISO_WITH_ZONE));
        content.setDataVersion(collected.snapshotHash().substring(0, 12));
        content.setAiGenerated(markdownResult.aiGenerated());
        content.setAiModel(markdownResult.model());

        AnnualGrowthReport report = existing != null ? existing : new AnnualGrowthReport();
        report.setSchoolId(user.getSchoolId() == null ? 1L : user.getSchoolId());
        report.setUserId(userId);
        report.setReportYear(targetYear);
        report.setStatus(1);
        report.setSnapshotHash(collected.snapshotHash());
        report.setReportJson(writeContent(content));
        report.setMarkdown(markdownResult.markdown());
        report.setAiGenerated(markdownResult.aiGenerated());
        report.setAiModel(markdownResult.model());
        report.setGeneratedAt(LocalDateTime.now(ZoneId.systemDefault()));
        report = reportRepository.save(report);
        log.info("年度成长报告已生成 userId={} year={} aiGenerated={} valid={} reportId={}",
                userId, targetYear, report.getAiGenerated(),
                content.getDataQuality() == null ? 0 : content.getDataQuality().getValid(), report.getId());
        return toView(report);
    }

    @Transactional(readOnly = true)
    public AnnualReportContent get(Long userId, Integer year) {
        AnnualGrowthReport report = requireOwned(userId, year);
        return toView(report);
    }

    @Transactional(readOnly = true)
    public List<AnnualReportListItem> list(Long userId) {
        List<AnnualReportListItem> list = new ArrayList<>();
        for (AnnualGrowthReport report : reportRepository.findByUserIdOrderByReportYearDesc(userId)) {
            AnnualReportListItem item = AnnualReportListItem.builder()
                    .year(report.getReportYear())
                    .aiGenerated(Boolean.TRUE.equals(report.getAiGenerated()))
                    .generatedAt(formatIso(report.getGeneratedAt()))
                    .build();
            try {
                AnnualReportContent c = readContent(report);
                Overview ov = c.getOverview();
                item.setHeadline(c.getHeadline());
                if (ov != null) {
                    item.setTotalRecords(ov.getTotalRecords());
                    item.setHonorCount(ov.getHonorCount());
                    item.setActivityCount(ov.getActivityCount());
                    item.setVolunteerCount(ov.getVolunteerCount());
                    item.setPracticeCount(ov.getPracticeCount());
                    item.setStudyCount(ov.getStudyCount());
                }
            } catch (Exception e) {
                log.warn("年度报告内容解析失败 reportId={}: {}", report.getId(), e.getMessage());
            }
            list.add(item);
        }
        return list;
    }

    // ==================== 内部方法 ====================

    private AnnualGrowthReport requireOwned(Long userId, Integer year) {
        if (year == null) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "报告年份不能为空");
        }
        return reportRepository.findByUserIdAndReportYear(userId, year)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST,
                        year + " 年度成长报告尚未生成，请先生成报告"));
    }

    private AnnualReportContent toView(AnnualGrowthReport report) {
        return readContent(report);
    }

    private AnnualReportContent readContent(AnnualGrowthReport report) {
        try {
            AnnualReportContent content = objectMapper.readValue(report.getReportJson(), AnnualReportContent.class);
            // Markdown 正文单独存于 markdown 列，读取时以列为准，避免与 JSON 快照重复
            if (report.getMarkdown() != null && !report.getMarkdown().isBlank()) {
                content.setMarkdown(report.getMarkdown());
            }
            return content;
        } catch (Exception e) {
            log.error("年度报告内容解析失败 reportId={}", report.getId(), e);
            throw new BusinessException(ResultCode.SYS_ERROR, "年度报告内容解析失败");
        }
    }

    private String writeContent(AnnualReportContent content) {
        String markdown = content.getMarkdown();
        content.setMarkdown(null);
        try {
            return objectMapper.writeValueAsString(content);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.SYS_ERROR, "年度报告内容序列化失败");
        } finally {
            content.setMarkdown(markdown);
        }
    }

    private static String formatIso(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneId.systemDefault()).format(ISO_WITH_ZONE);
    }
}
