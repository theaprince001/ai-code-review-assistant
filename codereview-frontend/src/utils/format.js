export function formatDate(value, withTime = false) {
  if (!value) return 'Not available'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return 'Not available'
  return new Intl.DateTimeFormat(undefined, withTime
    ? { dateStyle: 'medium', timeStyle: 'short' }
    : { dateStyle: 'medium' }).format(date)
}

export function githubPullRequestUrl(repositoryName, number) {
  if (!/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(repositoryName || '') || !Number.isInteger(number) || number < 1) return null
  const [owner, repository] = repositoryName.split('/')
  return `https://github.com/${encodeURIComponent(owner)}/${encodeURIComponent(repository)}/pull/${number}`
}

export function scoreText(value, available = true) {
  return available && Number.isFinite(value) ? `${Math.round(value)} / 100` : '—'
}
