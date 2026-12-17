# AI-Powered Code Review Assistant

An automated first-pass code reviewer that analyzes GitHub pull requests with Semgrep and Groq and produces structured findings. GitHub review publishing and dashboard results are planned for later sprints. Built as a demonstration of durable, crash-resistant backend architecture on a ₹0 infrastructure budget.

**Status:** Sprint 2 review pipeline implemented — durable webhook ingestion, GitHub diff extraction, Semgrep analysis and Groq review. Findings are not yet persisted or posted back to pull requests.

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
8. Later sprints will combine and persist findings, publish feedback, and display review history in the dashboard

Sprint 1 delivers steps 1–4. Sprint 2 implements steps 5–7. Publishing and dashboard functionality are not implemented yet.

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
