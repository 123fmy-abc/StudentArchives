package com.example.studentarchives.dto.Fmy.annualreport;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * 生成年度成长总结报告请求
 */
@Data
public class AnnualReportGenerateRequest {

    /** 报告年份，缺省为当前自然年 */
    @Min(value = 2000, message = "年份不能早于 2000")
    @Max(value = 2100, message = "年份不能晚于 2100")
    private Integer year;

    /** 是否强制重新生成（即使年度数据快照未变化，也重新调用大模型并覆盖旧报告） */
    private Boolean forceRefresh = Boolean.FALSE;
}
