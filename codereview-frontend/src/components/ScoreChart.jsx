const WIDTH = 640
const HEIGHT = 190
const PAD = { left: 38, right: 14, top: 14, bottom: 28 }

function pointX(index, count) {
  const usable = WIDTH - PAD.left - PAD.right
  return count < 2 ? PAD.left + usable / 2 : PAD.left + (index * usable) / (count - 1)
}

function pointY(score) {
  return PAD.top + (100 - score) / 100 * (HEIGHT - PAD.top - PAD.bottom)
}

export function ScoreChart({ points }) {
  if (!points?.length) {
    return <div className="chart-empty">Score trends appear after the first completed review.</div>
  }

  const line = points.map((point, index) => `${pointX(index, points.length)},${pointY(point.overallScore)}`).join(' ')
  return (
    <div className="chart-frame">
      <svg className="score-chart" viewBox={`0 0 ${WIDTH} ${HEIGHT}`} role="img" aria-label={`Overall review scores for ${points.length} completed reviews, in chronological order`}>
        {[0, 50, 100].map((tick) => (
          <g key={tick}>
            <line x1={PAD.left} x2={WIDTH - PAD.right} y1={pointY(tick)} y2={pointY(tick)} className="chart-grid" />
            <text x="4" y={pointY(tick) + 4} className="chart-label">{tick}</text>
          </g>
        ))}
        <polyline points={line} className="chart-line" />
        {points.map((point, index) => (
          <circle key={point.reviewId} cx={pointX(index, points.length)} cy={pointY(point.overallScore)} r="4" className="chart-dot">
            <title>{`${new Date(point.completedAt).toLocaleDateString()}: ${point.overallScore} / 100`}</title>
          </circle>
        ))}
        <text x={PAD.left} y={HEIGHT - 5} className="chart-label">Earlier</text>
        <text x={WIDTH - PAD.right} y={HEIGHT - 5} textAnchor="end" className="chart-label">Most recent</text>
      </svg>
    </div>
  )
}

const severities = [
  ['CRITICAL', 'Critical', 'critical'],
  ['HIGH', 'High', 'high'],
  ['MEDIUM', 'Medium', 'medium'],
  ['LOW', 'Low', 'low'],
  ['INFO', 'Info', 'info'],
]

export function SeverityChart({ counts = {} }) {
  const total = severities.reduce((sum, [key]) => sum + (counts[key] || 0), 0)
  if (!total) return <div className="chart-empty">No findings have been recorded yet.</div>
  return (
    <div className="severity-chart" role="img" aria-label={`Finding severity distribution: ${total} findings`}>
      {severities.map(([key, label, tone]) => {
        const value = counts[key] || 0
        const width = total ? (value / total) * 100 : 0
        return (
          <div className="severity-row" key={key}>
            <span className={`severity-dot severity-${tone}`} aria-hidden="true" />
            <span className="severity-label">{label}</span>
            <div className="severity-track" aria-hidden="true"><span className={`severity-fill severity-${tone}`} style={{ width: `${width}%` }} /></div>
            <strong>{value}</strong>
          </div>
        )
      })}
    </div>
  )
}
