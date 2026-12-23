package com.example.studentarchives.repository;

import com.example.studentarchives.entity.grade.GpaRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 课程成绩（GPA）记录 Repository（对应表 gpa_records）
 * <p>
 * 供评分重算模块读取课程成绩类数据源：required_course_scores（必修课平均分）、
 * course_excellent_rate（必修课优良率）等。
 */
@Repository
public interface GpaRecordRepository extends JpaRepository<GpaRecord, Long> {

    /**
     * 查询学生全部课程成绩记录（按课程代码排序）
     */
    List<GpaRecord> findByUserIdOrderByCourseCodeAsc(Long userId);

    /**
     * 查询学生某学期的课程成绩记录
     */
    List<GpaRecord> findByUserIdAndSemesterIdOrderByCourseCodeAsc(Long userId, Long semesterId);

    /**
     * 查询学生未软删除的全部课程成绩（年度成长报告聚合使用，过滤 deleted_at）。
     * 原生查询显式列出实体映射列，避免 BaseEntityNoUpdate 未映射 deleted_at 导致已删除成绩混入。
     */
    @Query(value = "SELECT id, school_id, user_id, semester_id, course_code, course_name, course_type, "
            + "attempt_no, score, gpa, credit, created_at FROM gpa_records "
            + "WHERE user_id = :userId AND deleted_at IS NULL", nativeQuery = true)
    List<GpaRecord> findActiveByUserId(@Param("userId") Long userId);
}
