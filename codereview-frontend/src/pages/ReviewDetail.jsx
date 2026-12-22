import { useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client.js'
import { queryKeys } from '../api/queryKeys.js'
import { ErrorState, LoadingState } from '../components/AsyncState.jsx'
import StatusBadge from '../components/StatusBadge.jsx'
import { formatDate, githubPullRequestUrl, scoreText } from '../utils/format.js'

const severityOrder = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'INFO']

function FindingCard({ finding }) {
  return <article className="finding-card">
    <div className="finding-meta"><span className={`finding-severity severity-${(finding.severity || 'info').toLowerCase()}`}>{finding.severity || 'INFO'}</span><span className="finding-category">{finding.category || 'Unclassified'}</span><span className="finding-source">{finding.source === 'STATIC_ANALYSIS' ? 'Semgrep' : finding.source === 'AI' ? 'Groq AI' : finding.source === 'BOTH' ? 'Semgrep + Groq' : finding.source || 'Source unavailable'}</span>{finding.lineNumber ? <span className="finding-line mono">Line {finding.lineNumber}</span> : null}
    </div>
    <h3>{finding.title || 'Finding'}</h3>
    <p className="finding-description">{finding.description}</p>
  </article>
}

export default function ReviewDetail() {
  const { reviewId: rawId } = useParams()
  const reviewId = Number(rawId)
  const validId = Number.isSafeInteger(reviewId) && reviewId > 0
  const [severity, setSeverity] = useState('')
  const [source, setSource] = useState('')
  const [category, setCategory] = useState('')
  const [file, setFile] = useState('')
  const review = useQuery({
    queryKey: queryKeys.review(reviewId),
    queryFn: ({ signal }) => api.get(`/api/reviews/${reviewId}`, signal),
    enabled: validId,
  })

  const findings = useMemo(() => {
    if (!review.data) return []
    return review.data.findingsByFile.flatMap((group) => group.findings.map((finding) => ({ ...finding, filePath: group.filePath })))
  }, [review.data])
  const files = useMemo(() => [...new Set(findings.map((finding) => finding.filePath))].sort(), [findings])
  const filteredFindings = findings.filter((finding) => (!severity || finding.severity === severity)
    && (!source || finding.source === source)
    && (!category || finding.category === category)
    && (!file || finding.filePath === file))
  const grouped = filteredFindings.reduce((result, finding) => {
    result[finding.filePath] ||= []
    result[finding.filePath].push(finding)
    return result
  }, {})

  if (!validId) return <div className="page-stack"><ErrorState error={new Error('The review identifier is invalid.')} title="Review not found" /></div>
  if (review.isPending) return <div className="page-stack"><LoadingState label="Loading review details" /></div>
  if (review.isError) return <div className="page-stack"><ErrorState error={review.error} onRetry={() => review.refetch()} title="Review details unavailable" /></div>
  const item = review.data
  const pullRequestUrl = githubPullRequestUrl(item.repositoryName, item.pullRequestNumber)
  const categories = [...new Set(findings.map((finding) => finding.category).filter(Boolean))].sort()
  const sources = [...new Set(findings.map((finding) => finding.source).filter(Boolean))].sort()

  return <div className="page-stack review-detail-page">
    <div className="back-link"><Link to="/reviews">← Review history</Link></div>
    <header className="review-detail-header">
      <div><div className="eyebrow">{item.repositoryName} · Pull request #{item.pullRequestNumber ?? '—'}</div><h1>{item.pullRequestTitle || 'Pull request review'}</h1><div className="review-header-meta">{item.reviewedCommitSha && <span className="mono sha-value">{item.reviewedCommitSha}</span>}{item.reviewedCommitSha && <span className="meta-separator">·</span>}<span>Created {formatDate(item.createdAt, true)}</span>{pullRequestUrl && <a href={pullRequestUrl} target="_blank" rel="noreferrer">Open pull request ↗</a>}</div></div>
      <div className="review-status-stack"><StatusBadge status={item.processingStatus} /><StatusBadge status={item.publicationStatus} kind="publication" /></div>
    </header>
    <section className="review-score-grid" aria-label="Persisted review scores">
      {[['Overall', item.overallScore], ['Code quality', item.qualityScore], ['Security', item.securityScore], ['Maintainability', item.maintainabilityScore]].map(([label, value], index) => <article className={`review-score-card ${index === 0 ? 'review-score-primary' : ''}`} key={label}><span>{label}</span><strong>{scoreText(value)}</strong><small>Heuristic score</small></article>)}
    </section>
    <div className="score-disclaimer">These scores are backend-calculated heuristics. They do not establish that code is secure, correct or ready to merge.</div>
    <section className="review-summary-grid">
      <article className="panel review-summary"><div className="eyebrow">Review summary</div><h2>What changed and why it matters</h2><p>{item.summary || 'No summary was recorded for this review.'}</p></article>
      <article className="panel review-risks"><div className="eyebrow">Risk summary</div><h2>Areas to inspect</h2><p>{item.riskSummary || 'No separate risk summary was recorded.'}</p></article>
    </section>
    <section className="panel findings-workspace"><div className="panel-heading"><div><div className="eyebrow">Code inspection</div><h2>Findings <span className="finding-count">{filteredFindings.length} / {findings.length}</span></h2></div><span className="quiet-tag">{files.length} files</span></div>
      <p className="finding-guidance">Automated findings are review signals; verify them against the pull request.</p>
      <div className="finding-filter-bar"><label><span className="field-label">Severity</span><select aria-label="Filter by severity" value={severity} onChange={(event) => setSeverity(event.target.value)}><option value="">All severities</option>{severityOrder.map((value) => <option key={value}>{value}</option>)}</select></label><label><span className="field-label">Source</span><select aria-label="Filter by finding source" value={source} onChange={(event) => setSource(event.target.value)}><option value="">All sources</option>{sources.map((value) => <option key={value} value={value}>{value === 'STATIC_ANALYSIS' ? 'Semgrep' : value === 'AI' ? 'Groq AI' : value === 'BOTH' ? 'Semgrep + Groq' : value}</option>)}</select></label><label><span className="field-label">Category</span><select aria-label="Filter by category" value={category} onChange={(event) => setCategory(event.target.value)}><option value="">All categories</option>{categories.map((value) => <option key={value}>{value}</option>)}</select></label><label className="file-filter"><span className="field-label">File</span><select aria-label="Filter by file" value={file} onChange={(event) => setFile(event.target.value)}><option value="">All files</option>{files.map((value) => <option key={value}>{value}</option>)}</select></label></div>
      {findings.length === 0 ? <div className="subtle-empty">This review has no stored findings.</div> : filteredFindings.length === 0 ? <div className="subtle-empty">No findings match the current filters.</div> : <div className="findings-layout"><nav className="file-navigation" aria-label="Finding files"><div className="file-nav-heading">Changed files</div>{Object.entries(grouped).map(([path, fileFindings]) => <a className="file-nav-item" href={`#file-${encodeURIComponent(path)}`} key={path}><code title={path}>{path}</code><span>{fileFindings.length}</span></a>)}</nav><div className="file-findings">{Object.entries(grouped).map(([path, fileFindings]) => <section className="file-section" id={`file-${encodeURIComponent(path)}`} key={path}><header className="file-heading"><code title={path}>{path}</code><span>{fileFindings.length} {fileFindings.length === 1 ? 'finding' : 'findings'}</span></header>{fileFindings.map((finding) => <FindingCard key={finding.id} finding={finding} />)}</section>)}</div></div>}
    </section>
    <section className="publication-meta panel"><div><div className="eyebrow">GitHub feedback</div><h2>Publication status</h2><p>Publishing is separate from analysis. Existing findings are reused when publication is retried.</p></div><div className="publication-facts"><div><span>Status</span><StatusBadge status={item.publicationStatus} kind="publication" /></div><div><span>Attempts</span><strong>{item.publicationAttempts ?? '—'}</strong></div><div><span>Published</span><strong>{formatDate(item.publishedAt, true)}</strong></div></div></section>
  </div>
}
