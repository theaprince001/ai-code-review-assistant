# PROJECT SPECIFICATION — AI-POWERED CODE REVIEW ASSISTANT

## 1. Project Identity

Author: Prince Raj

Project: AI-Powered Code Review Assistant

Domain: DevOps / Developer Tools

Backend: Java + Spring Boot

Database: PostgreSQL

Frontend: React

AI Provider: Groq for V1

Static Analysis: SpotBugs / Semgrep, according to the approved implementation plan.

The objective is to build a GitHub-integrated platform that automatically reviews pull requests using static analysis and AI.

## 2. Product Objective

When a developer opens or updates a GitHub pull request:

1. GitHub sends a webhook.
2. The backend verifies the webhook signature.
3. The backend checks delivery idempotency.
4. The webhook is recorded as a durable job.
5. A background worker processes the job.
6. The system extracts the pull request diff.
7. Static analysis identifies deterministic issues.
8. AI analyzes contextual code problems.
9. The review engine combines the findings.
10. The backend calculates quality scores.
11. The system publishes review feedback to GitHub.
12. The React dashboard displays review history and results.

## 3. LOCKED ARCHITECTURAL DECISIONS

Follow these decisions unless I explicitly approve a change.

### Webhook ingestion

- GitHub pull_request webhook.
- Support opened and synchronize actions.
- HMAC-SHA256 verification.
- Validate incoming payloads.
- Use X-GitHub-Delivery for idempotency.

### Durable job processing

Use PostgreSQL as the durable job queue.

Job statuses:

PENDING → PROCESSING → COMPLETED

Failure path:

PROCESSING → PENDING

After maximum attempts:

PROCESSING → FAILED

Required behavior:

- Atomic job claiming.
- Use FOR UPDATE SKIP LOCKED where appropriate.
- Short transaction for claiming.
- Perform external processing outside the database transaction.
- Separate transactions for completion and failure.
- Track attempts.
- Track locked_at.
- Track started_at.
- Track completed_at.
- Recover stale PROCESSING jobs.
- Enforce maximum attempts during both failure handling and recovery.
- Use optimistic locking through @Version.
- Prevent stale workers from overwriting newer job state.

### Idempotency

Use a unique delivery_id.

Prefer:

INSERT ... ON CONFLICT (delivery_id) DO NOTHING

Duplicate webhook deliveries must not create duplicate review jobs or duplicate AI processing.

### AI abstraction

Use:

AIReviewService

Groq is the only AI provider in V1.

Keep the AI integration behind an interface so the provider can be changed later.

Do not introduce another AI provider without approval.

### Review architecture

Combine:

- Deterministic static-analysis findings.
- Contextual AI findings.

Do not allow the LLM to be the sole source of truth.

### Scoring

The backend calculates the scores.

The LLM must not independently decide the final numeric score.

Treat the score as a transparent heuristic, not an objective measurement of code quality.

### Authentication and security

- JWT authentication for dashboard access.
- User identity must come from the authenticated principal.
- Never trust client-provided user_id for authorization.
- GitHub PAT must be protected at rest.
- Never log secrets or tokens.

### Rate limiting

V1 uses in-memory Bucket4j rate limiting.

Do not introduce distributed rate limiting or Redis without an actual requirement.

### Frontend

React dashboard should support:

- Login.
- Connected repositories.
- Repository listing.
- Review history.
- Pull request review details.
- Findings grouped by file.
- Severity information.
- Review scores.
- Review status.

### Observability

Include:

- Health checks.
- Structured logs.
- Job identifiers.
- Job status.
- Processing duration.
- Static analysis duration.
- AI latency.
- GitHub API duration.

## 4. DATABASE MODEL

Use the existing schema as the source of truth and inspect actual entity classes before changing anything.

Conceptual tables:

users
repositories
pull_requests
review_jobs
review_results
review_comments

Important relationships:

- User has multiple repositories.
- Repository has multiple pull requests.
- Pull request has multiple review jobs.
- Review job has review results.
- Review result has multiple review comments.

Preserve existing constraints and relationships.

## 5. DEVELOPMENT PHASES

Sprint 1 — Durable Webhook Ingestion.

Status: Completed baseline.

Sprint 2 — Review Pipeline.

Expected scope:

- GitHub diff extraction.
- Changed file handling.
- Static analysis integration.
- Groq AI integration.
- Structured finding output.
- Error handling for external integrations.
- Tests for the review pipeline.

Sprint 3 — Review Engine.

Expected scope:

- Merge static and AI findings.
- Normalize findings.
- Severity classification.
- Calculate code quality, security and maintainability scores.
- Generate review summaries.
- Persist review results.

Sprint 4 — GitHub Feedback.

Expected scope:

- Publish review summary.
- Publish findings to the pull request.
- Handle GitHub API failures.
- Avoid unintended duplicate comments.
- Respect GitHub API constraints.

Sprint 5 — React Dashboard.

Expected scope:

- Authentication.
- Repository management.
- Review history.
- Review detail pages.
- Score visualization.
- Finding navigation.

Do not implement future sprint functionality prematurely.

## 6. DECISION POLICY

Evaluate every new suggestion using this priority:

1. Correctness
2. Reliability
3. Simplicity
4. Interview value
5. Actual V1 requirement
6. Cost

Do not introduce Kafka, Redis, microservices, RAG, distributed workers or unnecessary infrastructure in V1.

Keep the application understandable and maintainable for a single developer.

## 7. IMPLEMENTATION RULE

Before implementing any sprint:

1. Inspect the existing code.
2. Compare the implementation against the sprint requirements.
3. Identify completed and missing functionality.
4. Create a file-level implementation plan.
5. Implement only the approved scope.
6. Write unit and integration tests.
7. Run the tests.
8. Debug failures.
9. Verify the implementation.
10. Produce a completion report.

Do not assume that a sprint is complete because a previous conversation said so. Verify the actual repository.

Do not silently modify the locked baseline.

When requirements are missing or ambiguous, identify the exact ambiguity and ask only the necessary question.

The project must remain consistent with its approved architecture and engineering principles.