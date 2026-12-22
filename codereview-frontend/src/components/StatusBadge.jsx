const labels = {
  PENDING: 'In queue',
  PROCESSING: 'Processing',
  COMPLETED: 'Analysis complete',
  FAILED: 'Failed',
  PUBLISHED: 'Published',
  PARTIAL: 'Partially published',
  SUPERSEDED: 'Outdated revision',
}

export default function StatusBadge({ status, kind = 'processing' }) {
  if (!status) return <span className="status-badge status-unknown">Not available</span>
  const normalized = String(status).toUpperCase()
  const label = kind === 'publication' && normalized === 'PENDING' ? 'Not published yet' : labels[normalized] || 'Unknown status'
  return <span className={`status-badge status-${normalized.toLowerCase()} status-kind-${kind}`}>{label}</span>
}
