package com.example.studentarchives.repository;

import com.example.studentarchives.entity.archive.ArchiveInternship;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 实习经历扩展表 Repository
 */
@Repository
public interface ArchiveInternshipRepository extends JpaRepository<ArchiveInternship, Long> {

    Optional<ArchiveInternship> findByArchiveId(Long archiveId);

    /** 按档案 ID 列表批量查询（年度成长报告聚合使用） */
    List<ArchiveInternship> findByArchiveIdIn(Collection<Long> archiveIds);
}
