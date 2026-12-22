import { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { EmptyState, ErrorState, LoadingState } from '../components/AsyncState.jsx'
import StatusBadge from '../components/StatusBadge.jsx'
import { formatDate, githubPullRequestUrl, scoreText } from '../utils/format.js'

export default function ReviewList() {
  const [searchParams, setSearchParams] = useSearchParams()
  const selectedRepository = searchParams.get('repositoryId') || ''
  const selectedStatus = searchParams.get('status') || ''
  const [page, setPage] = useState(0)
  const filters = { page, repositoryId: selectedRepository, status: selectedStatus }
  const reviews = useQuery({
    queryKey: queryKeys.reviews(filters),
    queryFn: ({ signal }) => {
      const query = new URLSearchParams({ page: String(page), size: '20', sort: 'createdAt,desc' })
      if (selectedRepository) query.set('repositoryId', selectedRepository)
      if (selectedStatus) query.set('status', selectedStatus)
      return api.get(`/api/reviews?${query}`, signal)
    },
    refetchInterval: (query) => query.state.data?.items?.some((item) => ['PENDING', 'PROCESSING'].includes(item.processingStatus)) ? 15_000 : false,
  })
  const repositories = useQuery({
    queryKey: queryKeys.repositories(0),
    queryFn: ({ signal }) => api.get('/api/repositories?page=0&size=100&sort=createdAt,desc', signal),
  })

  function updateFilter(name, value) {
    setPage(0)
    const next = new URLSearchParams(searchParams)
    if (value) next.set(name, value)
    else next.delete(name)
    setSearchParams(next, { replace: true })
  }

  return <div className="page-stack">
    <header className="page-heading"><div><div className="eyebrow">Review activity</div><h1>Review history</h1><p>Analysis and GitHub publication are tracked as separate states.</p></div></header>
    <section className="panel history-panel"><div className="panel-heading"><div><div className="eyebrow">Pull request reviews</div><h2>All review jobs</h2></div><span className="quiet-tag">{reviews.data?.totalItems ?? '—'} records</span></div>
      <div className="filter-bar"><label><span className="field-label">Repository</span><select aria-label="Filter by repository" value={selectedRepository} disabled={repositories.isPending || repositories.isError} onChange={(event) => updateFilter('repositoryId', event.target.value)}><option value="">All repositories</option>{repositories.data?.items.map((repository) => <option value={repository.id} key={repository.id}>{repository.fullName}</option>)}</select></label><label><span className="field-label">Processing status</span><select aria-label="Filter by processing status" value={selectedStatus} onChange={(event) => updateFilter('status', event.target.value)}><option value="">All statuses</option><option value="PENDING">In queue</option><option value="PROCESSING">Processing</option><option value="COMPLETED">Analysis complete</option><option value="FAILED">Failed</option></select></label><span className="filter-note">Newest first · 20 per page</span></div>
      {reviews.isPending ? <LoadingState label="Loading review history" /> : reviews.isError ? <ErrorState error={reviews.error} onRetry={() => reviews.refetch()} title="Review history unavailable" /> : reviews.data.items.length === 0 ? <EmptyState title="No reviews match these filters" action={<button className="button button-secondary" type="button" onClick={() => { setPage(0); setSearchParams({}, { replace: true }) }}>Clear filters</button>}>Reviews appear after a registered repository receives an opened or synchronized pull request event.</EmptyState> : <>
        <div className="table-wrap"><table><thead><tr><th>Pull request</th><th>Repository</th><th>Reviewed revision</th><th>Processing</th><th>Publication</th><th>Overall</th><th>Created</th></tr></thead><tbody>{reviews.data.items.map((review) => { const href = githubPullRequestUrl(review.repositoryName, review.pullRequestNumber); const title = review.pullRequestTitle || `Pull request #${review.pullRequestNumber ?? '—'}`; return <tr key={review.jobId}><td><div className="history-pr">{review.reviewId ? <Link className="table-primary" to={`/reviews/${review.reviewId}`}>{title}</Link> : <span className="table-primary">{title}</span>}<span className="history-links">{review.pullRequestNumber && <span className="table-sub mono">#{review.pullRequestNumber}</span>}{href && <a href={href} target="_blank" rel="noreferrer">Open PR ↗</a>}</span></div></td><td><Link className="mono table-link" to={selectedRepository ? `/repositories/${selectedRepository}` : '/repositories'}>{review.repositoryName}</Link></td><td className="mono">{review.reviewedCommitSha ? review.reviewedCommitSha.slice(0, 10) : '—'}</td><td><StatusBadge status={review.processingStatus} /></td><td><StatusBadge status={review.publicationStatus} kind="publication" /></td><td className="mono">{scoreText(review.overallScore, review.overallScore !== null)}</td><td>{formatDate(review.createdAt)}</td></tr> })}</tbody></table></div>
        <div className="pagination"><span>{reviews.data.totalItems} results · Page {reviews.data.page + 1} of {Math.max(1, reviews.data.totalPages)}</span><div><button className="button button-secondary" type="button" disabled={page === 0 || reviews.isFetching} onClick={() => setPage((current) => current - 1)}>Previous</button><button className="button button-secondary" type="button" disabled={page + 1 >= reviews.data.totalPages || reviews.isFetching} onClick={() => setPage((current) => current + 1)}>Next</button></div></div>
      </>}
    </section>
  </div>
}
