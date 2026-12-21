# AI-Powered Code Review Assistant

An automated first-pass code reviewer that analyzes GitHub pull requests with Semgrep and Groq and produces structured findings. GitHub review publishing and dashboard results are planned for later sprints. Built as a demonstration of durable, crash-resistant backend architecture on a ₹0 infrastructure budget.

**Status:** Sprint 3 review engine implemented — durable webhook ingestion, GitHub diff extraction, Semgrep analysis, Groq review, deterministic scoring and persisted review results. GitHub review publishing and dashboard results are planned for later sprints.

---

## What It Does

When a developer opens or updates a Pull Request, GitHub sends a webhook. The system:

1. Verifies the webhook is genuinely from GitHub (HMAC-SHA256)
2. Deduplicates it (GitHub can and does redeliver)
3. Persists a durable review job to PostgreSQL
4. A background worker claims the job and processes it asynchronously
5. Extracts the pull request diff
6. Runs Semgrep on available changed-file source
7. Requests structured review findings from Groq
8. Combines and normalizes the findings, calculates backend scores and persists the review
9. Later sprints will publish feedback and display review history in the dashboard

Sprint 1 delivers steps 1–4, Sprint 2 implements steps 5–7, and Sprint 3 implements step 8. GitHub feedback and dashboard functionality are not implemented yet.

---

## Why the Architecture Looks Like This

Most webhook handlers look like this:

```java
@PostMapping("/webhook")
public void handle(@RequestBody Payload p) {
    // do slow work inline
    aiReview(p);          // 30+ seconds
    postComment(p);
}
```

## Sprint 3 scoring and finding rules

The backend calculates all scores; Groq supplies findings and a category but never a score. Each score starts at 100 and loses points per unique finding, with a floor of 0:

| Severity | Penalty |
| --- | ---: |
| CRITICAL | 25 |
| HIGH | 15 |
| MEDIUM | 8 |
| LOW | 3 |
| INFO | 0 |

Code quality includes every finding. Security and maintainability scores include only findings in their respective categories. The overall score is the arithmetic mean of those three scores, rounded to the nearest integer. This is a deterministic heuristic, not an objective measure of code quality.

Finding paths use forward slashes; title and description whitespace is trimmed and collapsed. Missing or unrecognized Semgrep categories map to CODE_QUALITY; Groq findings must include a supported category. Duplicate identity is the path, line, title and description after case-insensitive text normalization. A duplicate is reported once; the highest severity is kept, source is marked as both when both providers report it, and the category priority is SECURITY, then MAINTAINABILITY, then CODE_QUALITY. Severity or category disagreements are counted in the generated summary. Findings with different normalized descriptions are kept separate because the engine cannot safely assume they describe the same issue. Invalid findings fail the review attempt instead of being silently discarded.

## Known review limitations

- GitHub file retrieval requests one source file at a time and stops after 30 pages of 100 files (3,000 files). If a pull request exceeds that limit, later files are not fetched. Source files larger than 1 MiB are left without source content. Groq receives all available patches in one request; the pipeline does not chunk large diffs or enforce a token budget. Large pull requests can therefore use substantial memory or exceed provider limits and be retried or ultimately fail.
- The worker uses a 10-minute stale-lock threshold and does not renew locks while external work runs. A long review can be reclaimed while the original worker is still active. Optimistic locking prevents the stale worker from overwriting the new job state, but external analysis and Groq calls may be repeated.
- The project has no versioned SQL migrations and relies on its existing Hibernate schema update. Sprint 3 adds nullable title/category columns and widens the stored file path; a disposable PostgreSQL 16.13 check confirmed the upgrade preserved synthetic Sprint 2 review data.

The PostgreSQL integration tests are opt-in with `REVIEW_POSTGRES_IT=true`. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.postgresql.Driver`, and `SPRING_JPA_HIBERNATE_DDL_AUTO=update` for a disposable PostgreSQL database before running `mvn verify`; the database integration tests clear their tables and must not run against application data. The default H2 profile does not enable these PostgreSQL-specific tests.
