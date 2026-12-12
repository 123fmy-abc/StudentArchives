package com.example.studentarchives.repository;

import com.example.studentarchives.entity.archive.AchievementCertificate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 成果墙证书 Repository
 */
@Repository
public interface AchievementCertificateRepository extends JpaRepository<AchievementCertificate, Long> {

    List<AchievementCertificate> findByUserId(Long userId);

    Optional<AchievementCertificate> findByIdAndUserId(Long id, Long userId);
}
