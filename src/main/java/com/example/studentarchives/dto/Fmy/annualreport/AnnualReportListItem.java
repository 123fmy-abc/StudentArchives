package com.example.studentarchives.dto.Fmy.annualreport;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 我的年度报告列表项
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnnualReportListItem {

    private Integer year;
    private String headline;
    private Integer totalRecords;
    private Integer honorCount;
    private Integer activityCount;
    private Integer volunteerCount;
    private Integer practiceCount;
    private Integer studyCount;
    private Boolean aiGenerated;
    private String generatedAt;
}
