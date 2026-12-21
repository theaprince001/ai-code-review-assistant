# AI-Powered Code Review Assistant

An automated first-pass code reviewer that analyzes GitHub pull requests with Semgrep and Groq, persists structured findings and publishes a summary plus valid inline feedback to GitHub. The React dashboard remains planned for Sprint 5. Built as a demonstration of durable backend architecture on a ₹0 infrastructure budget.

**Status:** Sprint 4 review pipeline and GitHub feedback implemented — durable webhook ingestion, GitHub diff extraction, Semgrep analysis, Groq review, deterministic scoring, persisted results and retryable GitHub feedback publication.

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
9. A separate publisher posts a summary and valid inline findings using the repository owner's encrypted GitHub PAT
10. Sprint 5 will display review history and findings in the dashboard

Sprint 1 delivers steps 1–4, Sprint 2 implements steps 5–7, Sprint 3 implements step 8, and Sprint 4 implements step 9. Dashboard functionality is not implemented yet.

## GitHub feedback publication

Review results retain the exact PR head SHA analyzed and whether a finding's line appeared on the new side of the extracted diff. The feedback worker verifies the repository, PR number, open state, current head SHA and PAT account before posting. It uses GitHub's [create review endpoint](https://docs.github.com/en/rest/pulls/reviews#create-a-review-for-a-pull-request) with `Pull requests: write` for inline comments and the [issue comment endpoint](https://docs.github.com/en/rest/issues/comments#create-an-issue-comment) with `Issues: write` or `Pull requests: write` for the summary.

The summary and each inline comment include a stable marker tied to the persisted review result, finding and reviewed SHA. Before a retry, the worker paginates existing comments and matches both the marker and the configured GitHub account. This reconciles accepted requests whose response was lost. Publication state and returned GitHub IDs are persisted separately from review generation; a retry never reruns Semgrep or Groq. The result is marked PUBLISHED, FAILED, PARTIAL or SUPERSEDED. Retryable failures use up to three attempts, honor GitHub `Retry-After`/rate-limit reset headers where provided, wait at least one minute for rate-limit responses without a timing header, and otherwise back off exponentially. The worker uses short PostgreSQL claim/update transactions and does not hold a database transaction open during HTTP calls.

User PATs use AES-GCM with a random 12-byte nonce and a 128-bit authentication tag. The database value format is `v1:` followed by URL-safe Base64 of nonce and ciphertext. Set `GITHUB_PAT_ENCRYPTION_KEY` to standard Base64 for a random 32-byte key (for example, generate one locally with PowerShell's `[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))`). Store it only in ignored `.env` or another secret store. The same key must be retained across restarts; a missing or changed key prevents PAT decryption. Existing values in `users.encrypted_pat` that do not use this format need to be re-encrypted before publication. No Sprint 4 API or dashboard for entering PATs was added.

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
- The feedback publisher also uses a 10-minute lease and does not renew it during HTTP calls. Stable comment markers and reconciliation limit duplicates, but a process that continues after lease recovery can still race another publisher between its last reconciliation and POST. Exactly-once external comment delivery is not guaranteed.
- GitHub provides no atomic operation that checks the current PR head and posts feedback together. The publisher rechecks the head before requests and before completing publication, pins inline reviews to the reviewed commit SHA, and shows that SHA in the summary, but the PR can still change between the final check and GitHub receiving the request.
- Feedback is not live-verified against a real GitHub repository. The REST API is mocked in automated tests. GitHub `422` validation errors are treated as permanent for that publication; if a summary already posted, the result is marked PARTIAL for manual inspection.
- The project has no versioned SQL migrations and relies on its existing Hibernate schema update. Sprint 3 added nullable title/category columns and widened the stored file path; Sprint 4 adds publication state/IDs and nullable inline eligibility plus a version column with default `0` so existing result rows can be updated safely. Disposable PostgreSQL checks verified schema update behavior and record preservation.

The ignored local `.env` can be initialized from `.env.example`. The example contains placeholders only. `GITHUB_TOKEN` remains an optional read token for diff extraction; feedback publication uses the encrypted PAT associated with the repository owner and never falls back to that shared token.

The PostgreSQL integration tests are opt-in with `REVIEW_POSTGRES_IT=true`. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.postgresql.Driver`, and `SPRING_JPA_HIBERNATE_DDL_AUTO=update` for a disposable PostgreSQL database before running `mvn verify`; the database integration tests clear their tables and must not run against application data. The default H2 profile does not enable these PostgreSQL-specific tests.
