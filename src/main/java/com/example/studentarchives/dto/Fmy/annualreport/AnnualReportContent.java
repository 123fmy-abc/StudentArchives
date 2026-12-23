package com.example.studentarchives.dto.Fmy.annualreport;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 年度成长总结报告结构化内容
 * <p>
 * 该对象整体序列化后存入 annual_growth_reports.report_json；
 * 大模型直接输出的 Markdown 正文单独存入 markdown 列，返回前端后由前端渲染样式。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnualReportContent {

    private Integer year;
    private String reportTitle;
    private String headline;
    private StudentInfo student;
    private Overview overview;
    private List<Section> sections;
    private LearningSummary learning;
    private List<TimelineItem> timeline;
    /** 规则兜底叙事，仅 AI 不可用时有值；正常情况下正文见 markdown */
    private Narrative narrative;
    private List<MonthlyStat> monthlyDistribution;
    private List<CategoryStat> categoryDistribution;
    private DataQuality dataQuality;
    /** 大模型直接输出的 Markdown 正文，由前端渲染样式 */
    private String markdown;
    private String generatedAt;
    private String dataVersion;
    private Boolean aiGenerated;
    private String aiModel;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StudentInfo {
        private String name;
        private String userNo;
        private String school;
        private String college;
        private String major;
        private String className;
        private String grade;
        private String degreeType;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Overview {
        private Integer totalRecords;
        private Integer honorCount;
        private Integer activityCount;
        private Integer volunteerCount;
        private Integer practiceCount;
        private Integer studyCount;
        private BigDecimal volunteerHours;
        private Integer activeMonths;
        private Integer totalCourses;
        private BigDecimal totalCredits;
        private BigDecimal averageScore;
        private BigDecimal weightedGpa;
        private Integer rankInClass;
        private Integer rankInMajor;
        private String firstRecordDate;
        private String lastRecordDate;
        private String topCategory;
        private String topCategoryName;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Section {
        private String code;
        private String name;
        private String englishName;
        private String tagline;
        private Integer count;
        private String summary;
        private List<Item> items;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private String id;
        private String sourceType;
        private Long sourceId;
        private String category;
        private String typeLabel;
        private String title;
        private String subtitle;
        private String date;
        private String dateLabel;
        private String period;
        private String description;
        private String metric;
        /** 志愿服务时长（小时），仅志愿服务记录有值 */
        private BigDecimal volunteerHours;
        private List<String> tags;
        private Boolean highlight;
        private String role;
        private String organization;
        private String location;

        /** 为同一申报下的多条子记录追加唯一后缀，避免前端 key 冲突 */
        public static class ItemBuilder {
            public ItemBuilder idSuffix(String suffix) {
                this.id = (this.id == null ? "" : this.id) + "-" + suffix;
                return this;
            }
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LearningSummary {
        private Integer totalCourses;
        private BigDecimal totalCredits;
        private BigDecimal averageScore;
        private BigDecimal weightedGpa;
        private Integer rankInClass;
        private Integer rankInMajor;
        private String latestSemester;
        private List<CourseItem> courses;
        private List<SemesterSummary> semesters;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CourseItem {
        private String courseName;
        private String courseCode;
        private String courseType;
        private BigDecimal credit;
        private BigDecimal score;
        private BigDecimal gpa;
        private String semesterName;
        private String date;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SemesterSummary {
        private String semesterName;
        private String startDate;
        private String endDate;
        private Integer courseCount;
        private BigDecimal totalCredit;
        private BigDecimal weightedGpa;
        private BigDecimal averageScore;
        private Integer rankInClass;
        private Integer rankInMajor;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TimelineItem {
        private String date;
        private String dateLabel;
        private String category;
        private String categoryName;
        private String title;
        private String subtitle;
        private String metric;
        private String sourceType;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Narrative {
        private String title;
        private String opening;
        @Builder.Default
        private Map<String, String> chapters = new LinkedHashMap<>();
        private String closing;
        @Builder.Default
        private List<String> keywords = new ArrayList<>();
        private String quote;
        private Boolean aiGenerated;
        /** ai / rule */
        private String source;
        private String model;
        private String note;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MonthlyStat {
        private Integer month;
        private String label;
        private Integer count;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CategoryStat {
        private String code;
        private String name;
        private Integer count;
        private BigDecimal percentage;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DataQuality {
        private Integer scanned;
        private Integer valid;
        private Integer filtered;
        private Integer invalidStatus;
        private Integer outOfYear;
        private Integer invalidContent;
        private Integer duplicates;
        private Integer irrelevant;
        @Builder.Default
        private List<String> notes = new ArrayList<>();
    }
}
