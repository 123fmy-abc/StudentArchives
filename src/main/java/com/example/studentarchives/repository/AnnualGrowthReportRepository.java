package com.example.studentarchives.repository;

import com.example.studentarchives.entity.report.AnnualGrowthReport;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 学生年度成长总结报告 Repository
 */
@Repository
public interface AnnualGrowthReportRepository extends JpaRepository<AnnualGrowthReport, Long> {

    Optional<AnnualGrowthReport> findByUserIdAndReportYear(Long userId, Integer reportYear);

    List<AnnualGrowthReport> findByUserIdOrderByReportYearDesc(Long userId);
}
