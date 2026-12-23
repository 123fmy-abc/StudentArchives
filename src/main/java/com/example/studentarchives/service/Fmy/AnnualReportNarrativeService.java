package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent;
import com.example.studentarchives.dto.Fmy.annualreport.AnnualReportContent.*;
import com.example.studentarchives.service.Lzw.LlmClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 年度成长报告 Markdown 生成服务
 * <p>
 * 将清洗后的真实年度数据交给大模型，由大模型直接输出 Markdown 正文，
 * 正文落库后由前端负责渲染样式；后端不再生成 HTML / PDF / 海报等任何排版内容。
 * 大模型未配置、超时或输出不可用时自动降级为规则 Markdown，保证报告始终可生成。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnualReportNarrativeService {

    private static final String SYSTEM_PROMPT = """
            你是一名高校学生发展中心的年度成长报告撰稿人。请根据系统提供的、已经过清洗的真实年度成长数据，
            为学生写一份中文年度成长总结，直接输出 Markdown 正文。
            必须遵守：
            1. 只能使用输入数据中明确存在的事实，不得编造任何奖项、活动、志愿时长、成绩、排名或数字；
            2. 某模块记录数为 0 时，不要虚构该模块经历，可简短表达留白与期待；
            3. 全文必须使用第二人称“你”直接对读者说话，禁止出现“我”“我们”“该生”“他/她”等表述，标题中不要出现学生姓名；
            4. 语气温暖、克制、具体、有画面感，避免空泛口号和夸张赞美；
            5. 排名只能按输入字段原样表述为“班级排名第 X 名”或“专业排名第 Y 名”，不得改写成年级排名、专业前百分比等输入中没有的表述；
            6. 建议的 Markdown 结构（标题层级可调整，但必须包含全部内容）：
               # 不超过 20 字的年度标题
               > 一句不超过 30 字的年度金句
               ## 年度概览
               用表格或列表呈现各分类记录数、志愿时长、课程数、学分、加权绩点、平均分与排名等真实数据。
               ## 成长篇章
               用三级标题分别展开荣誉、活动、志愿服务、实践、学习五个篇章，每篇 80-140 字。
               ## 年度关键词
               列出 5 个左右的年度关键词。
               ## 写在最后
               80-140 字，面向下一年的期许。
            7. 只输出 Markdown 正文，不要使用 ``` 代码块包裹，不要输出 JSON，不要添加任何解释性前后缀。
            """;

    /** Markdown 生成结果 */
    public record MarkdownResult(String markdown, boolean aiGenerated, String model) {
    }

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;

    /**
     * 生成年度报告 Markdown 正文，并回填 headline / narrative（仅规则兜底时填充 narrative）。
     */
    public MarkdownResult generateMarkdown(AnnualReportContent content) {
        Narrative fallback = buildFallback(content);
        if (content.getOverview() == null || content.getOverview().getTotalRecords() == null
                || content.getOverview().getTotalRecords() == 0) {
            // 年度没有有效记录时不调用大模型，避免模型凭空编造经历
            return useFallback(content, fallback);
        }
        try {
            String userPrompt = buildUserPrompt(content);
            LlmClient.ChatResult result = llmClient.chat(List.of(
                    new LlmClient.ChatMessage("system", SYSTEM_PROMPT),
                    new LlmClient.ChatMessage("user", userPrompt)
            ), 0.55, 3000);
            String markdown = normalizeMarkdown(result.content(), content);
            if (markdown == null) {
                log.warn("年度成长报告大模型输出不可用，已降级为规则 Markdown");
                return useFallback(content, fallback);
            }
            content.setHeadline(extractHeadline(markdown, fallback.getTitle()));
            return new MarkdownResult(markdown, true, result.model());
        } catch (Exception e) {
            log.warn("年度成长报告大模型生成失败，已降级为规则 Markdown: {}", e.getMessage());
            return useFallback(content, fallback);
        }
    }

    // ==================== AI 输出处理 ====================

    private MarkdownResult useFallback(AnnualReportContent content, Narrative fallback) {
        content.setNarrative(fallback);
        content.setHeadline(fallback.getTitle());
        return new MarkdownResult(AnnualReportMarkdownBuilder.build(content), false, null);
    }

    /** 去掉代码块包裹、统一第二人称，并校验内容长度是否可用 */
    private String normalizeMarkdown(String raw, AnnualReportContent content) {
        if (raw == null) {
            return null;
        }
        String markdown = raw.trim();
        if (markdown.startsWith("```")) {
            int firstLineEnd = markdown.indexOf('\n');
            markdown = firstLineEnd > 0 ? markdown.substring(firstLineEnd + 1) : "";
        }
        int fenceEnd = markdown.lastIndexOf("```");
        if (fenceEnd >= 0) {
            markdown = markdown.substring(0, fenceEnd);
        }
        markdown = markdown.trim();
        if (markdown.length() < 200 || !markdown.contains("#")) {
            return null;
        }
        String name = content.getStudent() == null ? null : content.getStudent().getName();
        if (name != null && !name.isBlank()) {
            markdown = markdown.replace(name + "同学", "你").replace(name, "你");
        }
        return markdown;
    }

    /** 取 Markdown 首个一级标题作为列表页标题 */
    private String extractHeadline(String markdown, String defaultTitle) {
        for (String line : markdown.split("\n")) {
            String text = line.trim();
            if (text.startsWith("# ")) {
                String title = text.substring(2).replace("**", "").trim();
                if (!title.isEmpty()) {
                    return title.length() <= 40 ? title : title.substring(0, 40);
                }
            }
        }
        return defaultTitle;
    }

    // ==================== Prompt 构造 ====================

    private String buildUserPrompt(AnnualReportContent content) throws Exception {
        Map<String, Object> prompt = new LinkedHashMap<>();
        prompt.put("year", content.getYear());
        Map<String, Object> student = new LinkedHashMap<>();
        student.put("name", safe(content.getStudent().getName()));
        student.put("school", safe(content.getStudent().getSchool()));
        student.put("major", safe(content.getStudent().getMajor()));
        student.put("className", safe(content.getStudent().getClassName()));
        prompt.put("student", student);

        Overview ov = content.getOverview();
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalRecords", ov.getTotalRecords());
        stats.put("honorCount", ov.getHonorCount());
        stats.put("activityCount", ov.getActivityCount());
        stats.put("volunteerCount", ov.getVolunteerCount());
        stats.put("volunteerHours", AnnualReportDataCollector.plain(ov.getVolunteerHours()));
        stats.put("practiceCount", ov.getPracticeCount());
        stats.put("studyCount", ov.getStudyCount());
        stats.put("activeMonths", ov.getActiveMonths());
        stats.put("totalCourses", ov.getTotalCourses());
        stats.put("totalCredits", AnnualReportDataCollector.plain(ov.getTotalCredits()));
        stats.put("averageScore", AnnualReportDataCollector.plain(ov.getAverageScore()));
        stats.put("weightedGpa", AnnualReportDataCollector.plain(ov.getWeightedGpa()));
        stats.put("rankInClass", ov.getRankInClass());
        stats.put("rankInMajor", ov.getRankInMajor());
        stats.put("topCategory", ov.getTopCategoryName());
        prompt.put("stats", stats);

        Map<String, Object> sections = new LinkedHashMap<>();
        for (Section section : content.getSections()) {
            Map<String, Object> sec = new LinkedHashMap<>();
            sec.put("name", section.getName());
            sec.put("count", section.getCount());
            List<Map<String, Object>> items = new ArrayList<>();
            for (Item item : section.getItems().stream().limit(10).collect(Collectors.toList())) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("title", item.getTitle());
                m.put("subtitle", safe(item.getSubtitle()));
                m.put("date", safe(item.getDateLabel()));
                m.put("metric", safe(item.getMetric()));
                m.put("tags", item.getTags() == null ? List.of() : item.getTags().stream().limit(4).collect(Collectors.toList()));
                items.add(m);
            }
            sec.put("items", items);
            sections.put(section.getCode(), sec);
        }
        prompt.put("sections", sections);

        LearningSummary learning = content.getLearning();
        if (learning != null) {
            Map<String, Object> learn = new LinkedHashMap<>();
            learn.put("latestSemester", safe(learning.getLatestSemester()));
            learn.put("totalCourses", learning.getTotalCourses());
            learn.put("totalCredits", AnnualReportDataCollector.plain(learning.getTotalCredits()));
            learn.put("weightedGpa", AnnualReportDataCollector.plain(learning.getWeightedGpa()));
            learn.put("averageScore", AnnualReportDataCollector.plain(learning.getAverageScore()));
            learn.put("rankInClass", learning.getRankInClass());
            learn.put("rankInMajor", learning.getRankInMajor());
            if (learning.getCourses() != null) {
                learn.put("topCourses", learning.getCourses().stream()
                        .filter(c -> c.getScore() != null)
                        .sorted(Comparator.comparing(CourseItem::getScore).reversed())
                        .limit(5)
                        .map(c -> Map.of("name", c.getCourseName(),
                                "score", AnnualReportDataCollector.plain(c.getScore()),
                                "credit", AnnualReportDataCollector.plain(c.getCredit())))
                        .collect(Collectors.toList()));
            }
            prompt.put("learning", learn);
        }
        return objectMapper.writeValueAsString(prompt);
    }

    // ==================== 规则兜底文案 ====================

    private Narrative buildFallback(AnnualReportContent content) {
        int year = content.getYear();
        Overview ov = content.getOverview();
        int total = ov.getTotalRecords() == null ? 0 : ov.getTotalRecords();
        Map<String, Section> sectionMap = content.getSections().stream()
                .collect(Collectors.toMap(Section::getCode, s -> s, (a, b) -> a, LinkedHashMap::new));

        String title;
        String opening;
        if (total == 0) {
            title = "新的一年，从第一笔记录开始";
            opening = "翻开 " + year + " 年的成长档案，暂时还没有已通过审核的成长记录。空白不是否定，而是一张等待落笔的纸——"
                    + "把做过的事、走过的路认真记下来，明年的这份报告就会有了属于你的故事。";
        } else {
            String topName = ov.getTopCategoryName();
            title = topName != null && !topName.isBlank() ? "把 " + year + " 写成" + topName + "的注脚" : "把这一年，写成成长";
            List<String> parts = new ArrayList<>();
            if (ov.getHonorCount() != null && ov.getHonorCount() > 0) parts.add(ov.getHonorCount() + " 项荣誉");
            if (ov.getActivityCount() != null && ov.getActivityCount() > 0) parts.add(ov.getActivityCount() + " 项活动");
            if (ov.getVolunteerCount() != null && ov.getVolunteerCount() > 0) {
                parts.add(ov.getVolunteerCount() + " 项志愿服务（" + AnnualReportDataCollector.plain(ov.getVolunteerHours()) + " 小时）");
            }
            if (ov.getPracticeCount() != null && ov.getPracticeCount() > 0) parts.add(ov.getPracticeCount() + " 项实践");
            if (ov.getStudyCount() != null && ov.getStudyCount() > 0) parts.add(ov.getStudyCount() + " 项学习记录");
            opening = "翻开 " + year + " 年的成长档案，共有 " + total + " 条记录被认真收藏："
                    + String.join("、", parts) + "。"
                    + (ov.getActiveMonths() != null && ov.getActiveMonths() > 0
                    ? "从春到冬，你有 " + ov.getActiveMonths() + " 个月都在用行动为成长落笔。" : "")
                    + "这些看似普通的日常，连起来就是你这一年的轮廓。";
        }

        Map<String, String> chapters = new LinkedHashMap<>();
        chapters.put("honor", chapterHonor(sectionMap.get("honor")));
        chapters.put("activity", chapterActivity(sectionMap.get("activity")));
        chapters.put("volunteer", chapterVolunteer(sectionMap.get("volunteer"), ov));
        chapters.put("practice", chapterPractice(sectionMap.get("practice")));
        chapters.put("study", chapterStudy(sectionMap.get("study"), content.getLearning()));

        String closing;
        if (total == 0) {
            closing = "成长不需要惊天动地，先把今天做成的事记下来，就是很好的开始。愿你在 " + (year + 1)
                    + " 年写下第一笔，也写下更多值得回看的瞬间。";
        } else {
            closing = year + " 的故事已经装订成册，但成长从来不是完成时。愿你在新的一年里，继续把想做的事写进档案，"
                    + "把走过的路变成底气；也别忘了，偶尔停下来，为已经走了很远的自己鼓一次掌。";
        }

        List<String> keywords = new ArrayList<>();
        for (Section s : content.getSections()) {
            if (s.getCount() != null && s.getCount() > 0) {
                keywords.add(s.getName());
            }
        }
        if (keywords.isEmpty()) {
            keywords.add("新的起点");
        }
        if (keywords.size() > 5) {
            keywords = new ArrayList<>(keywords.subList(0, 5));
        }
        String quote = total == 0 ? "先记录，再出发。" : "凡所经历，皆为序章；凡所坚持，终成底气。";

        return Narrative.builder()
                .title(title)
                .opening(opening)
                .chapters(chapters)
                .closing(closing)
                .keywords(keywords)
                .quote(quote)
                .aiGenerated(false)
                .source("rule")
                .model(null)
                .note(null)
                .build();
    }

    private String chapterHonor(Section s) {
        if (s == null || s.getCount() == null || s.getCount() == 0) {
            return "这一篇章在这一年暂时留白。留白不是遗憾，而是下一段故事可以落笔的地方。";
        }
        return "这一年，你在荣誉篇章留下 " + s.getCount() + " 个高光时刻" + topTitles(s) + "。每一份肯定背后，"
                + "都是反复打磨的日夜，也为接下来的挑战积攒了底气。";
    }

    private String chapterActivity(Section s) {
        if (s == null || s.getCount() == null || s.getCount() == 0) {
            return "这一篇章在这一年暂时留白。留白不是遗憾，而是下一段故事可以落笔的地方。";
        }
        return "在活动与组织工作中，你记录了 " + s.getCount() + " 段经历" + topTitles(s) + "。你在协作与担当里被看见，"
                + "也让大学生活有了更具体的形状。";
    }

    private String chapterVolunteer(Section s, Overview ov) {
        if (s == null || s.getCount() == null || s.getCount() == 0) {
            return "这一篇章在这一年暂时留白。留白不是遗憾，而是下一段故事可以落笔的地方。";
        }
        return "你把 " + AnnualReportDataCollector.plain(ov.getVolunteerHours()) + " 小时写进志愿服务，共参与 "
                + s.getCount() + " 项" + topTitles(s) + "。把时间交给他人，也让善意留下了可以被看见的刻度。";
    }

    private String chapterPractice(Section s) {
        if (s == null || s.getCount() == null || s.getCount() == 0) {
            return "这一篇章在这一年暂时留白。留白不是遗憾，而是下一段故事可以落笔的地方。";
        }
        return "走出课堂，你在实践里完成了 " + s.getCount() + " 次真实世界的练习" + topTitles(s) + "。"
                + "从“知道”到“做到”的距离，就是这样一步一步走短的。";
    }

    private String chapterStudy(Section s, LearningSummary learning) {
        boolean hasItems = s != null && s.getCount() != null && s.getCount() > 0;
        if (!hasItems) {
            return "这一篇章在这一年暂时留白。留白不是遗憾，而是下一段故事可以落笔的地方。";
        }
        List<String> parts = new ArrayList<>();
        if (learning != null && learning.getTotalCourses() != null && learning.getTotalCourses() > 0) {
            parts.add("修读 " + learning.getTotalCourses() + " 门课程");
        }
        if (learning != null && learning.getWeightedGpa() != null) {
            parts.add("加权绩点 " + AnnualReportDataCollector.plain(learning.getWeightedGpa()));
        }
        if (learning != null && learning.getAverageScore() != null) {
            parts.add("平均分 " + AnnualReportDataCollector.plain(learning.getAverageScore()));
        }
        if (learning != null && learning.getRankInClass() != null) {
            parts.add("班级排名第 " + learning.getRankInClass() + " 名");
        }
        String base = parts.isEmpty() ? "学习篇章共记录 " + s.getCount() + " 项成长" : String.join("，", parts);
        return base + topTitles(s) + "。把知识读进心里，也把成绩写进成长，这一年的积累会在未来慢慢显形。";
    }

    private String topTitles(Section s) {
        if (s.getItems() == null || s.getItems().isEmpty()) {
            return "";
        }
        List<String> titles = s.getItems().stream().limit(2).map(Item::getTitle).collect(Collectors.toList());
        return "，包括「" + String.join("」「", titles) + "」" + (s.getItems().size() > 2 ? "等" : "");
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
