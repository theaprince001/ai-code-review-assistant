package com.prince.codereview.repository;

import com.prince.codereview.model.Repository;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface RepositoryRepository extends JpaRepository<Repository, Long> {
    Optional<Repository> findByFullName(String fullName);
    List<Repository> findByUserId(Long userId);
    Page<Repository> findByUserId(Long userId, Pageable pageable);
    Optional<Repository> findByIdAndUserId(Long id, Long userId);
    boolean existsByIdAndUserId(Long id, Long userId);
    boolean existsByUserId(Long userId);
    long countByUserId(Long userId);
    long countByUserIdAndActiveTrue(Long userId);
    long countByUserIdAndActiveFalse(Long userId);
    boolean existsByGithubRepoId(Long githubRepoId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select repository from Repository repository where repository.id = :repositoryId")
    Optional<Repository> findByIdForUpdate(@Param("repositoryId") Long repositoryId);

    @Query("select count(p) from PullRequest p where p.repository.id = :repositoryId and p.repository.user.id = :userId")
    long countPullRequestsOwned(@Param("repositoryId") Long repositoryId, @Param("userId") Long userId);
}
