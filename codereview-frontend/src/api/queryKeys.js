export const queryKeys = {
  dashboard: ['dashboard-overview'],
  githubConnection: ['github-connection'],
  repositories: (page = 0) => ['repositories', page],
  repository: (id) => ['repository', id],
  webhookSetup: (id) => ['repository', id, 'webhook-setup'],
  repositoryReviews: (id, page = 0) => ['repository', id, 'reviews', page],
  pullRequests: (id, page = 0) => ['repository', id, 'pull-requests', page],
  reviews: (filters) => ['reviews', filters],
  review: (id) => ['review', id],
}
