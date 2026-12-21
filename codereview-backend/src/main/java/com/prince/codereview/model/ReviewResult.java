package com.prince.codereview.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

@Entity
@Table(name = "review_results")
@Getter
@Setter
public class ReviewResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "review_job_id", nullable = false, unique = true)
    private ReviewJob reviewJob;

    @Column(name = "overall_score")
    private int overallScore;

    @Column(name = "quality_score")
    private int qualityScore;

    @Column(name = "security_score")
    private int securityScore;

    @Column(name = "maintainability_score")
    private int maintainabilityScore;

    @Column(name = "summary_text", length = 4000)
    private String summaryText;

    @Column(name = "risks_text", length = 4000)
    private String risksText;

    @Column(name = "reviewed_head_sha", length = 64)
    private String reviewedHeadSha;

    @Column(name = "changed_file_count")
    private Integer changedFileCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "publication_status", length = 16)
    private PublicationStatus publicationStatus;

    @Column(name = "publication_attempts")
    private Integer publicationAttempts = 0;

    @Column(name = "publication_locked_at")
    private LocalDateTime publicationLockedAt;

    @Column(name = "publication_next_attempt_at")
    private LocalDateTime publicationNextAttemptAt;

    @Column(name = "publication_error", length = 1000)
    private String publicationError;

    @Column(name = "github_issue_comment_id")
    private Long githubIssueCommentId;

    @Version
    @Column(name = "publication_version", nullable = false, columnDefinition = "bigint default 0")
    private Long publicationVersion;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
