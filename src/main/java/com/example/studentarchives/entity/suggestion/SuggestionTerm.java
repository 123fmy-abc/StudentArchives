package com.example.studentarchives.entity.suggestion;

import com.example.studentarchives.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

@Getter
@Setter
@Entity
@Table(name = "suggestion_terms")
@SQLRestriction(BaseEntity.DELETED_AT_IS_NULL)
public class SuggestionTerm extends BaseEntity {

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "category", nullable = false, length = 50)
    private String category;

    @Column(name = "term", nullable = false, length = 255)
    private String term;

    @Column(name = "normalized_term", nullable = false, length = 255)
    private String normalizedTerm;

    @Column(name = "source", nullable = false, length = 30)
    private String source = "history";

    @Column(name = "usage_count", nullable = false)
    private Integer usageCount = 0;

    @Column(name = "status", nullable = false)
    private Integer status = 1;
}
