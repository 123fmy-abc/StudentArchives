package com.example.studentarchives.repository;

import com.example.studentarchives.entity.message.TeacherNotificationRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/**
 * 教师班级批量通知发送记录 Repository
 */
@Repository
public interface TeacherNotificationRecordRepository extends JpaRepository<TeacherNotificationRecord, Long> {

    /** 教师本人的发送记录，按发送时间倒序 */
    Page<TeacherNotificationRecord> findByTeacherIdOrderByIdDesc(Long teacherId, Pageable pageable);
}
