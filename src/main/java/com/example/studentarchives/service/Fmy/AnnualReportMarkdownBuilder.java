package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 年度成长总结报告规则兜底 Markdown 构建器
 * <p>
 * 仅在 AI 不可用或输出不可用时，按结构化数据拼装 Markdown 正文；
 * 正常情况下 Markdown 由大模型直接生成，存库后交由前端渲染样式。
 */
public final class AnnualReportMarkdownBuilder {

    private AnnualReportMarkdownBuilder() {
    }

    public static String build(AnnualReportContent content) {
        StringBuilder sb = new StringBuilder(8192);
        StudentInfo st = content.getStudent();
        Overview ov = content.getOverview();
        Narrative narrative = content.getNarrative();

        sb.append("# ").append(content.getYear()).append(" 年度成长总结报告\n\n");
        if (narrative != null && hasText(narrative.getTitle())) {
            sb.append("> **").append(inline(narrative.getTitle())).append("**\n\n");
        }
        sb.append("| 项目 | 内容 |\n| --- | --- |\n");
        sb.append("| 姓名 | ").append(cell(st.getName())).append(" |\n");
        sb.append("| 学校 | ").append(cell(st.getSchool())).append(" |\n");
        sb.append("| 学院 / 专业 / 班级 | ").append(cell(join(st.getCollege(), st.getMajor(), st.getClassName()))).append(" |\n");
        sb.append("| 报告年度 | ").append(content.getYear()).append(" |\n");
        sb.append("| 生成时间 | ").append(cell(content.getGeneratedAt())).append(" |\n");
        sb.append("| 叙事来源 | ").append(Boolean.TRUE.equals(content.getAiGenerated()) ? "AI 生成" : "系统模板生成").append(" |\n\n");

        // 一、年度概览
        sb.append("## 一、年度概览\n\n");
        sb.append("| 指标 | 数值 |\n| --- | --- |\n");
        sb.append("| 成长记录总数 | ").append(nvl(ov.getTotalRecords())).append(" |\n");
        sb.append("| 荣誉 | ").append(nvl(ov.getHonorCount())).append(" |\n");
        sb.append("| 活动 | ").append(nvl(ov.getActivityCount())).append(" |\n");
        sb.append("| 志愿服务 | ").append(nvl(ov.getVolunteerCount())).append(" 项 / ")
                .append(AnnualReportDataCollector.plain(ov.getVolunteerHours())).append(" 小时 |\n");
        sb.append("| 实践 | ").append(nvl(ov.getPracticeCount())).append(" |\n");
        sb.append("| 学习 | ").append(nvl(ov.getStudyCount())).append(" |\n");
        if (ov.getTotalCourses() != null && ov.getTotalCourses() > 0) {
            sb.append("| 课程 / 总学分 | ").append(ov.getTotalCourses()).append(" 门 / ")
                    .append(AnnualReportDataCollector.plain(ov.getTotalCredits())).append(" 学分 |\n");
        }
        if (ov.getWeightedGpa() != null) {
            sb.append("| 加权绩点 / 平均分 | ").append(AnnualReportDataCollector.plain(ov.getWeightedGpa()))
                    .append(" / ").append(AnnualReportDataCollector.plain(ov.getAverageScore())).append(" |\n");
        }
        if (ov.getRankInClass() != null) {
            sb.append("| 班级排名 | 第 ").append(ov.getRankInClass()).append(" 名 |\n");
        }
        if (ov.getRankInMajor() != null) {
            sb.append("| 专业排名 | 第 ").append(ov.getRankInMajor()).append(" 名 |\n");
        }
        sb.append('\n');

        if (narrative != null) {
            sb.append("## 二、年度关键词\n\n");
            if (narrative.getKeywords() != null && !narrative.getKeywords().isEmpty()) {
                List<String> kws = new ArrayList<>();
                for (String k : narrative.getKeywords()) {
                    kws.add("`" + k + "`");
                }
                sb.append(String.join("  ", kws)).append("\n\n");
            }
            sb.append("## 三、年度叙事\n\n");
            if (hasText(narrative.getOpening())) {
                sb.append(inline(narrative.getOpening())).append("\n\n");
            }
            if (narrative.getChapters() != null) {
                for (Section section : content.getSections()) {
                    String chapter = narrative.getChapters().get(section.getCode());
                    if (hasText(chapter)) {
                        sb.append("### ").append(section.getName()).append("\n\n").append(inline(chapter)).append("\n\n");
                    }
                }
            }
            if (hasText(narrative.getClosing())) {
                sb.append(inline(narrative.getClosing())).append("\n\n");
            }
            if (hasText(narrative.getQuote())) {
                sb.append("> ").append(inline(narrative.getQuote())).append("\n\n");
            }
        }

        // 四、成长记录
        sb.append("## 四、成长记录\n\n");
        int chapterNo = 1;
        for (Section section : content.getSections()) {
            sb.append("### 4.").append(chapterNo++).append(" ").append(section.getName())
                    .append("（").append(nvl(section.getCount())).append("）\n\n");
            if (hasText(section.getSummary())) {
                sb.append(section.getSummary()).append("\n\n");
            }
            if ("study".equals(section.getCode())) {
                appendLearning(sb, content.getLearning());
            }
            if (section.getItems() != null && !section.getItems().isEmpty()) {
                for (Item item : section.getItems()) {
                    sb.append("- **").append(inline(item.getTitle())).append("**");
                    if (hasText(item.getSubtitle())) {
                        sb.append(" — ").append(inline(item.getSubtitle()));
                    }
                    List<String> meta = new ArrayList<>();
                    if (hasText(item.getDateLabel())) {
                        meta.add(item.getDateLabel());
                    }
                    if (hasText(item.getMetric())) {
                        meta.add(item.getMetric());
                    }
                    if (!meta.isEmpty()) {
                        sb.append("（").append(String.join("，", meta)).append("）");
                    }
                    sb.append('\n');
                    if (hasText(item.getDescription())) {
                        sb.append("  - ").append(inline(item.getDescription())).append('\n');
                    }
                }
                sb.append('\n');
            } else if (!"study".equals(section.getCode())) {
                sb.append("- 本年度暂无").append(section.getName()).append("记录。\n\n");
            }
        }

        // 五、月度足迹
        sb.append("## 五、月度足迹\n\n");
        sb.append("| 月份 | 成长事件数 |\n| --- | --- |\n");
        if (content.getMonthlyDistribution() != null) {
            for (MonthlyStat m : content.getMonthlyDistribution()) {
                sb.append("| ").append(m.getLabel()).append(" | ").append(m.getCount()).append(" |\n");
            }
        }
        sb.append('\n');

        // 六、数据说明
        DataQuality dq = content.getDataQuality();
        if (dq != null) {
            sb.append("## 六、数据说明\n\n");
            sb.append("本报告基于档案系统中 ").append(content.getYear()).append(" 年的真实记录自动整理：共扫描 ")
                    .append(nvl(dq.getScanned())).append(" 条，纳入 ").append(nvl(dq.getValid()))
                    .append(" 条，过滤 ").append(nvl(dq.getFiltered())).append(" 条（未通过审核 ")
                    .append(nvl(dq.getInvalidStatus())).append(" 条、年份外 ").append(nvl(dq.getOutOfYear()))
                    .append(" 条、内容无效 ").append(nvl(dq.getInvalidContent())).append(" 条、重复 ")
                    .append(nvl(dq.getDuplicates())).append(" 条、无关类型 ").append(nvl(dq.getIrrelevant())).append(" 条）。\n\n");
            if (dq.getNotes() != null) {
                for (String note : dq.getNotes()) {
                    sb.append("- ").append(note).append('\n');
                }
            }
            sb.append('\n');
        }
        sb.append("---\n\n");
        sb.append("*本报告由学生档案系统自动生成，数据版本 ").append(cell(content.getDataVersion())).append("。*\n");
        return sb.toString();
    }

    private static void appendLearning(StringBuilder sb, LearningSummary learning) {
        if (learning == null) {
            return;
        }
        if (learning.getCourses() == null || learning.getCourses().isEmpty()) {
            sb.append("本年度暂无课程成绩明细。\n\n");
            return;
        }
        sb.append("| 课程 | 类型 | 学分 | 成绩 | 绩点 | 学期 |\n| --- | --- | --- | --- | --- | --- |\n");
        for (CourseItem c : learning.getCourses()) {
            sb.append("| ").append(cell(c.getCourseName())).append(" | ").append(cell(c.getCourseType()))
                    .append(" | ").append(num(c.getCredit())).append(" | ").append(num(c.getScore()))
                    .append(" | ").append(num(c.getGpa())).append(" | ").append(cell(c.getSemesterName())).append(" |\n");
        }
        sb.append('\n');
    }

    private static String join(String... values) {
        List<String> parts = new ArrayList<>();
        for (String v : values) {
            if (hasText(v)) {
                parts.add(v.trim());
            }
        }
        return parts.isEmpty() ? "—" : String.join(" / ", parts);
    }

    private static String num(BigDecimal value) {
        return value == null ? "—" : AnnualReportDataCollector.plain(value);
    }

    private static String nvl(Integer value) {
        return value == null ? "0" : String.valueOf(value);
    }

    private static String cell(String value) {
        return hasText(value) ? value.trim().replace("|", "\\|").replace("\n", " ") : "—";
    }

    private static String inline(String value) {
        return hasText(value) ? value.trim().replaceAll("\\s+", " ") : "";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
