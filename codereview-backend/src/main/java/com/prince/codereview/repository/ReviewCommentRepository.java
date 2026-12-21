package com.prince.codereview.repository;

import com.prince.codereview.model.ReviewComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface ReviewCommentRepository extends JpaRepository<ReviewComment, Long> {
    List<ReviewComment> findByReviewResultId(Long reviewResultId);

    @Query("""
            select comment from ReviewComment comment
            where comment.reviewResult.id = :resultId
              and comment.reviewResult.reviewJob.pullRequest.repository.user.id = :userId
            order by comment.filePath, comment.lineNumber, comment.id
            """)
    List<ReviewComment> findOwnedByResultId(@Param("resultId") Long resultId, @Param("userId") Long userId);

    @Query("""
            select comment.severity, count(comment) from ReviewComment comment
            where comment.reviewResult.reviewJob.pullRequest.repository.user.id = :userId
            group by comment.severity
            """)
    List<Object[]> countOwnedBySeverity(@Param("userId") Long userId);
}
