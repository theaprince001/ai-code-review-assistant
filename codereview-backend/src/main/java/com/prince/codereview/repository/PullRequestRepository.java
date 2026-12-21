package com.prince.codereview.repository;

import com.prince.codereview.model.PullRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface PullRequestRepository extends JpaRepository<PullRequest, Long> {
    Optional<PullRequest> findByRepositoryIdAndGithubPrNumber(Long repositoryId, Integer prNumber);

    @Query(value = """
            select p from PullRequest p join fetch p.repository r
            where r.id = :repositoryId and r.user.id = :userId
            """,
            countQuery = "select count(p) from PullRequest p join p.repository r where r.id = :repositoryId and r.user.id = :userId")
    Page<PullRequest> findOwnedByRepository(@Param("repositoryId") Long repositoryId,
                                            @Param("userId") Long userId, Pageable pageable);
}
