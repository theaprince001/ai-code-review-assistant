import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { EmptyState, ErrorState, LoadingState } from '../components/AsyncState.jsx'
import StatusBadge from '../components/StatusBadge.jsx'
import { ScoreChart, SeverityChart } from '../components/ScoreChart.jsx'
import { formatDate, scoreText } from '../utils/format.js'

function Metric({ label, value, note, tone = '' }) {
  return <article className={`metric-card ${tone}`}><div className="metric-label">{label}</div><div className="metric-value">{value}</div><div className="metric-note">{note}</div></article>
}

function ScoreMetric({ label, value, noReviews }) {
  return <article className="score-metric"><div className="score-metric-top"><span>{label}</span><span className="score-dot" aria-hidden="true" /></div><strong>{noReviews ? '—' : scoreText(value)}</strong><small>{noReviews ? 'No completed reviews' : 'Heuristic score'}</small></article>
}

export default function Overview() {
  const overview = useQuery({
    queryKey: queryKeys.dashboard,
    queryFn: ({ signal }) => api.get('/api/dashboard/overview', signal),
  })

  return (
    <div className="page-stack">
      <header className="page-heading"><div><div className="eyebrow">Review operations</div><h1>Overview</h1><p>A clear view of repository activity and completed review work.</p></div><Link className="button button-secondary" to="/reviews">Open review history <span aria-hidden="true">↗</span></Link></header>
      {overview.isPending ? <LoadingState label="Loading dashboard" /> : overview.isError ? <ErrorState error={overview.error} onRetry={() => overview.refetch()} title="Dashboard data unavailable" /> : <Dashboard data={overview.data} />}
    </div>
  )
}

function Dashboard({ data }) {
  const noReviews = data.completedReviews === 0
  return <>
    <section className="metric-grid" aria-label="Review activity">
      <Metric label="Connected repositories" value={data.connectedRepositories} note={`${data.activeRepositories} active · ${data.inactiveRepositories} inactive`} tone="metric-accent" />
      <Metric label="Completed reviews" value={data.completedReviews} note="Persisted review results" />
      <Metric label="In progress" value={data.pendingReviews + data.processingReviews} note={`${data.pendingReviews} queued · ${data.processingReviews} processing`} />
      <Metric label="Failed reviews" value={data.failedReviews} note="Jobs at the retry ceiling" tone={data.failedReviews ? 'metric-warning' : ''} />
    </section>
    <section className="score-summary panel">
      <div className="panel-heading score-heading"><div><div className="eyebrow">Persisted review scores</div><h2>Score profile</h2></div><span className="heuristic-note">Heuristic indicators · not merge readiness</span></div>
      <div className="score-metric-grid">
        <ScoreMetric label="Overall" value={data.scoreStatistics.averageOverall} noReviews={noReviews} />
        <ScoreMetric label="Code quality" value={data.scoreStatistics.averageQuality} noReviews={noReviews} />
        <ScoreMetric label="Security" value={data.scoreStatistics.averageSecurity} noReviews={noReviews} />
        <ScoreMetric label="Maintainability" value={data.scoreStatistics.averageMaintainability} noReviews={noReviews} />
      </div>
    </section>
    <section className="dashboard-panels">
      <article className="panel chart-panel"><div className="panel-heading"><div><div className="eyebrow">Latest completed reviews</div><h2>Score trend</h2></div><span className="chart-key"><i /> Overall</span></div><ScoreChart points={data.scoreTrend} /></article>
      <article className="panel chart-panel"><div className="panel-heading"><div><div className="eyebrow">Recorded findings</div><h2>Severity distribution</h2></div><span className="chart-total">{Object.values(data.findingsBySeverity || {}).reduce((sum, count) => sum + count, 0)} total</span></div><SeverityChart counts={data.findingsBySeverity} /></article>
    </section>
    {data.connectedRepositories === 0 && <EmptyState title="Connect a repository to begin" action={<Link className="button button-primary" to="/settings">Connect GitHub</Link>}>Connect GitHub, then register a repository to start receiving reviews. This dashboard does not create or configure GitHub webhooks automatically.</EmptyState>}
    {data.connectedRepositories > 0 && noReviews && data.recentActivity.length === 0 && <section className="next-step panel"><div className="next-step-mark" aria-hidden="true">01</div><div><div className="eyebrow">Next step</div><h2>Register a pull request repository</h2><p>Review history will appear after a configured repository receives an opened or synchronized pull request event.</p></div><Link className="button button-secondary" to="/repositories">View repositories</Link></section>}
    <section className="panel recent-panel"><div className="panel-heading"><div><div className="eyebrow">Latest activity</div><h2>Recent reviews</h2></div><Link className="text-link" to="/reviews">All reviews <span aria-hidden="true">→</span></Link></div>
      {data.recentActivity.length === 0 ? <div className="subtle-empty">No review jobs yet.</div> : <div className="table-wrap"><table><thead><tr><th>Pull request</th><th>Repository</th><th>Processing</th><th>Publication</th><th>Score</th><th>Created</th></tr></thead><tbody>{data.recentActivity.slice(0, 5).map((review) => <tr key={review.jobId}><td><Link className="table-primary" to={review.reviewId ? `/reviews/${review.reviewId}` : '/reviews'}>{review.pullRequestTitle || `Pull request #${review.pullRequestNumber}`}</Link><span className="table-sub mono">#{review.pullRequestNumber ?? '—'}</span></td><td className="mono">{review.repositoryName}</td><td><StatusBadge status={review.processingStatus} /></td><td><StatusBadge status={review.publicationStatus} kind="publication" /></td><td className="mono">{scoreText(review.overallScore, review.overallScore !== null)}</td><td>{formatDate(review.createdAt)}</td></tr>)}</tbody></table></div>}
    </section>
  </>
}
