package com.example.studentarchives.repository;

import com.example.studentarchives.entity.suggestion.SuggestionTerm;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SuggestionTermRepository extends JpaRepository<SuggestionTerm, Long> {

    List<SuggestionTerm> findTop200BySchoolIdAndCategoryAndStatusAndNormalizedTermStartingWithOrderByUsageCountDescTermAsc(
            Long schoolId, String category, Integer status, String normalizedPrefix);

    Optional<SuggestionTerm> findBySchoolIdAndCategoryAndNormalizedTerm(
            Long schoolId, String category, String normalizedTerm);
}
