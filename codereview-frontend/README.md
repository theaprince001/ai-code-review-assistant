# Patchvane frontend

React and Vite client for Patchvane. The dashboard displays owned repositories, review status, scores and findings from the authenticated Spring Boot API. Automated tests use synthetic API responses and do not call GitHub or Groq.

## Requirements

- Node.js 22.18 or newer (required by the resolved development toolchain).
- npm.
- The Spring Boot backend for live local API use.

## Local setup

From this directory:

```sh
npm ci
cp .env.example .env
npm run dev
```

On Windows PowerShell, use `Copy-Item .env.example .env` for the copy step. The only frontend setting is public browser configuration:

| Variable | Default | Purpose |
| --- | --- | --- |
| `VITE_API_BASE_URL` | `http://localhost:8080` | Spring Boot API origin. Use the backend HTTPS URL for an HTTPS deployment. |

The backend must allow the Vite origin in `CORS_ALLOWED_ORIGINS` (the local backend default is `http://localhost:5173`). Never put backend secrets or GitHub tokens in this file. `.env` is ignored; `.env.example` is safe to commit.

## Application behavior

- Login, registration and existing account claim use the current `/api/auth` endpoints. Access JWTs stay in memory; a browser reload requires signing in again. There is no refresh-token or password-reset flow.
- GitHub PAT connection, replacement and disconnection use `/api/github/connection`. The PAT is sent only to the backend, cleared from the form after submission, and not placed in query cache or browser storage.
- Repository registration verifies GitHub access through the backend. Webhooks are configured manually; the interface does not create them on GitHub. Registration and secret rotation return a one-time webhook secret, which is shown only in the current page memory. The setup endpoint cannot retrieve an old secret.
- Overview metrics, review history and review details use backend values. Processing and publication status are displayed separately. Finding text is rendered as text, not HTML.
- Frontend route protection is for navigation only. Backend ownership checks remain authoritative.

## Verification

```sh
npm run lint
npm run test -- --run
npm run build
npm run test:e2e
npm audit --audit-level=moderate
```

Vitest and Testing Library cover authentication, API errors, credential cleanup, repository actions, review filters and safe finding rendering. Playwright uses explicitly synthetic API fixtures; it does not create live accounts or repositories. Install its browser once when needed with `npx playwright install chromium`. Browser screenshots from the Playwright visual run are written to `artifacts/screenshots/` and contain synthetic data only.

## Current limitations

- No persistent or refreshable browser session; reload requires a new login.
- No email verification, password reset, account profile edits or automated GitHub webhook creation.
- Webhook secrets are one-time values. Rotation invalidates the old value, so the GitHub webhook must be updated manually.
- Review search and date filters are not available in the backend contract. History supports the backend's page, repository and processing-status filters only.
- Backend rate limiting is in-memory and local to one instance.
- GitHub and Groq live integrations remain dependent on backend configuration and are not exercised by frontend test fixtures.
