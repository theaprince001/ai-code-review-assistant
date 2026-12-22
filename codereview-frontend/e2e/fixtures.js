export const user = {
  id: 7,
  email: 'reviewer@example.test',
  createdAt: '2026-05-08T09:20:00',
  githubConnected: true,
  githubUsername: 'reviewer-sample',
}

export const reviewDetail = {
  reviewId: 74,
  jobId: 82,
  repositoryName: 'northstar/platform-api',
  pullRequestNumber: 214,
  pullRequestTitle: 'Harden repository access checks',
  reviewedCommitSha: 'b7d2a0474c592a31a4e9ef85b3a12a7bce7f1402',
  summary: 'The change adds repository access checks. One branch still accepts an owner identifier from the request before checking the authenticated account.',
  riskSummary: 'Review the repository owner comparison and make sure failed authorization cannot reveal private project metadata.',
  qualityScore: 86,
  securityScore: 78,
  maintainabilityScore: 90,
  overallScore: 85,
  processingStatus: 'COMPLETED',
  publicationStatus: 'PARTIAL',
  publicationAttempts: 2,
  createdAt: '2026-05-08T08:42:00',
  completedAt: '2026-05-08T08:44:20',
  publishedAt: null,
  findingsByFile: [
    { filePath: 'src/main/java/com/northstar/repository/RepositoryAccessService.java', findings: [
      { id: 1, title: 'Verify the authenticated owner', description: 'The repository lookup uses an owner value from the request. Compare it with the authenticated account before returning repository data.', severity: 'HIGH', category: 'SECURITY', source: 'AI', lineNumber: 84 },
      { id: 2, title: 'Avoid broad exception translation', description: 'This catch block maps unrelated database failures to the same response and hides whether the requested resource was missing.', severity: 'MEDIUM', category: 'CODE_QUALITY', source: 'STATIC_ANALYSIS', lineNumber: 113 },
    ] },
    { filePath: 'src/main/java/com/northstar/api/RepositoryController.java', findings: [
      { id: 3, title: 'Keep ownership in the service boundary', description: 'The route accepts a repository identifier. Confirm every service call derives user identity from the verified principal.', severity: 'HIGH', category: 'SECURITY', source: 'BOTH', lineNumber: 57 },
      { id: 4, title: 'Validate the repository name', description: 'The value is passed to an external API and should keep the owner/name format enforced at the request boundary.', severity: 'LOW', category: 'MAINTAINABILITY', source: 'AI', lineNumber: 31 },
    ] },
    { filePath: 'src/main/java/com/northstar/config/ApiErrorHandler.java', findings: [
      { id: 5, title: 'Preserve a stable error shape', description: 'Return the documented error body for this validation branch so clients can present consistent feedback.', severity: 'INFO', category: 'CODE_QUALITY', source: 'AI', lineNumber: 29 },
    ] },
    { filePath: 'src/test/java/com/northstar/repository/RepositoryAccessServiceTest.java', findings: [
      { id: 6, title: 'Cover a cross-owner request', description: 'Add a regression case for an authenticated user requesting a repository owned by a different account.', severity: 'MEDIUM', category: 'SECURITY', source: 'AI', lineNumber: 90 },
      { id: 7, title: 'Assert the forbidden result', description: 'The existing test verifies that a service method was called but does not assert the returned authorization outcome.', severity: 'LOW', category: 'CODE_QUALITY', source: 'STATIC_ANALYSIS', lineNumber: 102 },
    ] },
    { filePath: 'README.md', findings: [
      { id: 8, title: 'Document the access contract', description: 'Clarify that repository ownership is evaluated from the authenticated user and cannot be selected by request input.', severity: 'INFO', category: 'MAINTAINABILITY', source: 'AI', lineNumber: null },
    ] },
  ],
}

export const reviewHistory = {
  items: [
    { jobId: 82, reviewId: 74, repositoryName: 'northstar/platform-api', pullRequestNumber: 214, pullRequestTitle: 'Harden repository access checks', reviewedCommitSha: reviewDetail.reviewedCommitSha, overallScore: 85, qualityScore: 86, securityScore: 78, maintainabilityScore: 90, processingStatus: 'COMPLETED', publicationStatus: 'PARTIAL', createdAt: reviewDetail.createdAt, completedAt: reviewDetail.completedAt },
    { jobId: 81, reviewId: null, repositoryName: 'northstar/platform-api', pullRequestNumber: 212, pullRequestTitle: 'Document request limits', reviewedCommitSha: null, overallScore: null, qualityScore: null, securityScore: null, maintainabilityScore: null, processingStatus: 'PROCESSING', publicationStatus: null, createdAt: '2026-05-08T08:12:00', completedAt: null },
  ],
  page: 0,
  size: 20,
  totalItems: 2,
  totalPages: 1,
}

const repositoryPage = {
  items: [
    { id: 18, githubRepositoryId: 506712, fullName: 'northstar/platform-api', active: true, createdAt: '2026-04-10T14:10:00' },
    { id: 19, githubRepositoryId: 506713, fullName: 'northstar/worker', active: false, createdAt: '2026-04-14T11:35:00' },
  ],
  page: 0,
  size: 20,
  totalItems: 2,
  totalPages: 1,
}

const dashboard = {
  connectedRepositories: 2,
  activeRepositories: 1,
  inactiveRepositories: 1,
  completedReviews: 14,
  pendingReviews: 1,
  processingReviews: 1,
  failedReviews: 1,
  findingsBySeverity: { CRITICAL: 1, HIGH: 8, MEDIUM: 13, LOW: 17, INFO: 4 },
  scoreStatistics: { averageOverall: 84.2, averageQuality: 86.4, averageSecurity: 78.5, averageMaintainability: 87.8 },
  scoreTrend: [
    { reviewId: 68, completedAt: '2026-05-02T10:00:00', overallScore: 74, qualityScore: 76, securityScore: 68, maintainabilityScore: 78 },
    { reviewId: 70, completedAt: '2026-05-04T10:00:00', overallScore: 79, qualityScore: 80, securityScore: 74, maintainabilityScore: 82 },
    { reviewId: 72, completedAt: '2026-05-06T10:00:00', overallScore: 83, qualityScore: 85, securityScore: 77, maintainabilityScore: 86 },
    { reviewId: 74, completedAt: '2026-05-08T08:44:20', overallScore: 85, qualityScore: 86, securityScore: 78, maintainabilityScore: 90 },
  ],
  recentActivity: reviewHistory.items,
}

export async function mockApi(page, { reviewDetails = reviewDetail } = {}) {
  await page.route((url) => url.pathname.startsWith('/api/'), async (route) => {
    const url = new URL(route.request().url())
    const path = url.pathname
    const method = route.request().method()
    let body
    let status = 200
    if (path === '/api/auth/login' && method === 'POST') body = { accessToken: 'synthetic-browser-fixture-token', tokenType: 'Bearer', expiresInSeconds: 3600, user }
    else if (path === '/api/auth/register' && method === 'POST') { body = { accessToken: 'synthetic-browser-fixture-token', tokenType: 'Bearer', expiresInSeconds: 3600, user }; status = 201 }
    else if (path === '/api/auth/me') body = user
    else if (path === '/api/github/connection') body = { connected: true, githubUserId: 98041, githubUsername: user.githubUsername }
    else if (path === '/api/dashboard/overview') body = dashboard
    else if (path === '/api/repositories' && method === 'GET') body = repositoryPage
    else if (path === '/api/repositories/18') body = { id: 18, githubRepositoryId: 506712, fullName: 'northstar/platform-api', active: true, createdAt: '2026-04-10T14:10:00', pullRequestCount: 22, reviewCount: 14 }
    else if (path === '/api/repositories/18/webhook-setup') body = { url: 'https://reviews.example.test/api/webhooks/18', events: ['pull_request'], actions: ['opened', 'synchronize'], secretConfigured: true }
    else if (path === '/api/repositories/18/reviews') body = reviewHistory
    else if (path === '/api/repositories/18/pull-requests') body = { items: [{ id: 311, number: 214, title: 'Harden repository access checks', author: 'reviewer-sample', branch: 'security/repository-owner-check', status: 'open', createdAt: '2026-05-08T08:42:00' }], page: 0, size: 10, totalItems: 1, totalPages: 1 }
    else if (path === '/api/reviews') body = reviewHistory
    else if (path === '/api/reviews/74') body = reviewDetails
    else { body = { code: 'not_found', message: 'The requested resource was not found' }; status = 404 }
    await route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
  })
}

export async function signIn(page) {
  await page.goto('/login')
  await page.getByLabel('Email').fill(user.email)
  await page.getByRole('textbox', { name: 'Password' }).fill('synthetic-browser-password')
  await page.getByRole('button', { name: 'Sign in' }).click()
  await page.getByRole('heading', { name: 'Overview' }).waitFor()
}
