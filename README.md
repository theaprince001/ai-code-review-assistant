# Patchvane

Patchvane reviews GitHub pull requests with Semgrep and Groq, combines their findings, and publishes eligible feedback to GitHub. The authenticated dashboard provides repository management, review history, scores and finding inspection.

Live GitHub publication requires a GitHub personal access token and webhook configuration. AI-assisted review requires Groq credentials.

Frontend development requires Node.js 22.18 or newer and npm. See [`codereview-frontend/README.md`](codereview-frontend/README.md) for setup and test commands.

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
10. Authenticated dashboard APIs expose review history, scores, publication state and findings to the React frontend

## GitHub feedback publication

Review results retain the exact PR head SHA analyzed and whether a finding's line appeared on the new side of the extracted diff. The feedback worker verifies the repository, PR number, open state, current head SHA and immutable GitHub account ID resolved from the stored PAT before posting. The configured GitHub HTTP client refuses redirects so authorization headers cannot be forwarded to a redirect target. It uses GitHub's [create review endpoint](https://docs.github.com/en/rest/pulls/reviews#create-a-review-for-a-pull-request) with `Pull requests: write` for inline comments and the [issue comment endpoint](https://docs.github.com/en/rest/issues/comments#create-an-issue-comment) with `Issues: write` or `Pull requests: write` for the summary.

The summary and each inline comment include a stable marker tied to the persisted review result, finding and reviewed SHA. Before a retry, the worker paginates existing comments and matches both the marker and the configured GitHub account. This reconciles accepted requests whose response was lost. Publication state and returned GitHub IDs are persisted separately from review generation; a retry never reruns Semgrep or Groq. The result is marked PUBLISHED, FAILED, PARTIAL or SUPERSEDED. Retryable failures use up to three attempts, honor GitHub `Retry-After`/rate-limit reset headers where provided, wait at least one minute for rate-limit responses without a timing header, and otherwise back off exponentially. The worker uses short PostgreSQL claim/update transactions and does not hold a database transaction open during HTTP calls.

User PATs use AES-GCM with a random 12-byte nonce and a 128-bit authentication tag. The database value format is `v1:` followed by URL-safe Base64 of nonce and ciphertext. Set `GITHUB_PAT_ENCRYPTION_KEY` to standard Base64 for a random 32-byte key (for example, generate one locally with PowerShell's `[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))`). Store it only in ignored `.env` or another secret store. The same key must be retained across restarts; a missing or changed key prevents PAT decryption. Authenticated backend endpoints manage the user's GitHub connection.

---

## Architecture overview

The webhook handler verifies and persists each delivery as a durable PostgreSQL job. A worker claims jobs and performs analysis outside the short claim/update transactions. A separate publisher posts persisted results, so publication retries do not regenerate findings. PostgreSQL uniqueness constraints and optimistic locking handle duplicate deliveries and stale workers. The Spring Boot backend provides the dashboard APIs and uses PostgreSQL as the database and job queue.

## Scoring and finding rules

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
- AI findings can be false positives. The historical synthetic evaluation included an incorrect JDBC `ResultSet` leak finding; the current prompt addresses `Statement` ownership, but that prompt change has not been verified in a successful live run. Finding deduplication uses normalized exact matches, so differently worded duplicate findings can remain separate. Semgrep focuses on ranges that intersect added lines and can miss an unchanged line made unsafe by a deleted guard.
- A review with unavailable source or a file lacking a patch can have incomplete findings; the summary reports partial coverage in those cases. A missing or truncated patch whose GitHub change counts do not reconcile fails review extraction instead of producing a partial review.
- Feedback is not live-verified against a real GitHub repository. The REST API is mocked in automated tests. GitHub `422` validation errors are treated as permanent for that publication; if a summary already posted, the result is marked PARTIAL for manual inspection.
- The project has no versioned SQL migrations and relies on Hibernate schema update. The entity mappings preserve existing review data while adding finding metadata, publication state and optimistic-lock versions. PostgreSQL checks verify schema compatibility and record preservation.
- Synthetic Groq evaluation results are historical and use a SQL line-10 acceptance alternative that cannot be proven to have been declared before the updated run. The final prompt and context implementation has not completed a live accuracy evaluation: its only controlled request attempt timed out without a response. See the [review evaluation and verification report](codereview-backend/docs/review-evaluation.md) for historical metrics, deterministic test results and limitations.

## Authentication, authorization and API

Application access tokens are signed JWTs with a configurable expiration. The API uses the `Authorization: Bearer <token>` header; it does not use cookies, so CSRF protection is disabled for the stateless API. Logout is client-side token deletion; there is no refresh-token or server-side revocation endpoint. CORS allows only the exact origins in `CORS_ALLOWED_ORIGINS`.

| Method and path | Purpose |
| --- | --- |
| `POST /api/auth/register` | Create an account and issue an access token |
| `POST /api/auth/login` | Verify credentials and issue an access token |
| `POST /api/auth/legacy-claim` | Claim an existing passwordless account by proving its recorded GitHub identity with a PAT |
| `GET /api/auth/me` | Return the authenticated user's public profile |
| `GET /api/github/connection` | Return GitHub connection status without the PAT |
| `PUT /api/github/connection` | Validate, encrypt and replace the user's GitHub PAT |
| `DELETE /api/github/connection` | Remove the stored PAT while retaining connected repositories and history |
| `POST /api/repositories` | Verify and register a repository; returns its webhook secret once |
| `GET /api/repositories?page=0&size=20&sort=createdAt,desc` | List only the current user's repositories |
| `GET /api/repositories/{repositoryId}` | Return repository details and review counts |
| `PUT /api/repositories/{repositoryId}/activation` | Activate or deactivate a repository |
| `GET /api/repositories/{repositoryId}/webhook-setup` | Return the URL and events needed for manual GitHub configuration |
| `POST /api/repositories/{repositoryId}/webhook-secret` | Rotate the webhook secret; returns it once |
| `GET /api/dashboard/overview` | Return owner-scoped counts, severity totals, score statistics, trend and recent activity |
| `GET /api/reviews?page=0&size=20&sort=createdAt,desc` | Return paginated review-job history; optional `repositoryId` and `status` filters are supported |
| `GET /api/repositories/{repositoryId}/reviews` | Return paginated review history for an owned repository |
| `GET /api/repositories/{repositoryId}/pull-requests` | Return paginated pull requests for an owned repository |
| `GET /api/reviews/{reviewId}` | Return an owned review and findings grouped by file |

All repository, pull request, review and finding access is scoped through the authenticated user's internal database ID. Pagination is limited to 100 rows and accepts only stable `createdAt,asc` or `createdAt,desc` sorting. Review processing status and GitHub publication status are separate fields; older results may have a null publication status.

Existing passwordless account rows cannot log in until claimed through `/api/auth/legacy-claim`. A matching email and current GitHub username are not sufficient: the backend requires a previously recorded immutable GitHub account ID or verifies the identity of the PAT already stored on that row, then checks that the submitted PAT resolves to the same GitHub account ID. If the old PAT is absent, expired, or cannot be decrypted, automated claiming fails closed and requires operator-assisted recovery; no default password is assigned. A successful claim keeps the existing internal user ID and repository history. New accounts are not email-verified. Passwords over BCrypt's 72-byte UTF-8 input limit are rejected on registration and login.

Pending review jobs are claimable only while the repository is active and its owner has a stored PAT. Deactivation or disconnecting a PAT leaves pending work queued until the repository is reactivated or a PAT is connected again. An invalid PAT is retried up to the worker's existing three-attempt ceiling and then the job is marked failed. A worker that already loaded a credential can finish an external request that was in flight when a repository was deactivated or a PAT was disconnected; publication rechecks state before starting, but cannot cancel a request already sent to GitHub.

GitHub PATs are sent only to the backend and encrypted at rest with the existing AES-GCM service. No shared `GITHUB_TOKEN` fallback exists in review analysis or publication. For a fine-grained PAT, restrict repository access to the selected repositories and grant `Contents: read` for source files and `Pull requests: read/write` for PR inspection and inline review publication. The persisted summary comment and reconciliation require `Issues: write` or `Pull requests: write` (and comment reads use either corresponding read permission). The `/user` identity check requires no extra permission for fine-grained PATs. Webhooks are configured manually, so no `Webhooks: write` permission is required. Confirm the current endpoint matrix in [GitHub's fine-grained token permissions reference](https://docs.github.com/en/rest/authentication/permissions-required-for-fine-grained-personal-access-tokens), [pull request REST documentation](https://docs.github.com/en/rest/pulls/pulls), [issue comments REST documentation](https://docs.github.com/en/rest/issues/comments), and [authenticated-user REST documentation](https://docs.github.com/en/rest/users/users).

Bucket4j limits are configurable in `.env.example`. Registration and login are limited by the socket peer address; authenticated dashboard and credential-management requests are limited by internal user ID. Forwarded IP headers are ignored. Configure trusted network proxies so the application sees the correct client address at its socket. Buckets are in memory, reset on application restart, and are local to one instance; they do not coordinate limits across instances.

The ignored local `.env` can be initialized from `.env.example`. The example contains placeholders only. Required settings include the PostgreSQL connection, `JWT_SIGNING_SECRET` (Base64 of exactly 32 random bytes), `GITHUB_PAT_ENCRYPTION_KEY` (Base64 of 32 random bytes), and the existing Groq credentials. Keep actual credentials only in `.env` or a secret store, never in frontend configuration.

The PostgreSQL integration tests are opt-in with `REVIEW_POSTGRES_IT=true`. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.postgresql.Driver`, and `SPRING_JPA_HIBERNATE_DDL_AUTO=update` for a disposable PostgreSQL database before running `mvn verify`; the database integration tests clear their tables and must not run against application data. The default H2 profile does not enable these PostgreSQL-specific tests.

## Web dashboard

The Patchvane React/Vite interface supports account registration, login and existing account claim; authenticated sessions; GitHub PAT connection management; owned repository registration and activation; manual webhook setup and one-time secret rotation; dashboard metrics; paginated review history; and review details with file-grouped findings and severity/source/category/file filters. Semgrep and AI-assisted findings are identified separately.

Frontend setup and commands are documented in [`codereview-frontend/README.md`](codereview-frontend/README.md). The public `VITE_API_BASE_URL` setting points the browser to Spring Boot; local CORS must allow `http://localhost:5173`. Tokens and credentials are not stored in browser storage. Automated browser fixtures use synthetic data and do not contact GitHub or Groq.
