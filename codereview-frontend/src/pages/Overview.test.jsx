import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen } from '@testing-library/react'
import Overview from './Overview.jsx'
import { jsonResponse, renderWithRouter } from '../test/helpers.jsx'

const emptyOverview = {
  connectedRepositories: 0,
  activeRepositories: 0,
  inactiveRepositories: 0,
  completedReviews: 0,
  pendingReviews: 0,
  processingReviews: 0,
  failedReviews: 0,
  findingsBySeverity: { CRITICAL: 0, HIGH: 0, MEDIUM: 0, LOW: 0, INFO: 0 },
  scoreStatistics: { averageOverall: 0, averageQuality: 0, averageSecurity: 0, averageMaintainability: 0 },
  scoreTrend: [],
  recentActivity: [],
}

describe('dashboard overview', () => {
  beforeEach(() => vi.stubGlobal('fetch', vi.fn()))

  it('shows honest empty score state and next steps when no reviews exist', async () => {
    fetch.mockResolvedValue(jsonResponse(emptyOverview))
    renderWithRouter(<Overview />)
    expect(await screen.findAllByText('No completed reviews')).toHaveLength(4)
    expect(screen.getByText('No findings have been recorded yet.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Connect GitHub' })).toBeInTheDocument()
  })

  it('renders backend statistics and chronological score points when data is available', async () => {
    fetch.mockResolvedValue(jsonResponse({
      ...emptyOverview,
      connectedRepositories: 3,
      activeRepositories: 2,
      inactiveRepositories: 1,
      completedReviews: 2,
      findingsBySeverity: { CRITICAL: 1, HIGH: 2, MEDIUM: 3, LOW: 4, INFO: 5 },
      scoreStatistics: { averageOverall: 81.5, averageQuality: 84, averageSecurity: 75, averageMaintainability: 86 },
      scoreTrend: [
        { reviewId: 5, completedAt: '2026-03-01T00:00:00', overallScore: 80, qualityScore: 82, securityScore: 74, maintainabilityScore: 84 },
        { reviewId: 6, completedAt: '2026-03-02T00:00:00', overallScore: 83, qualityScore: 86, securityScore: 76, maintainabilityScore: 88 },
      ],
    }))
    renderWithRouter(<Overview />)
    expect(await screen.findByText('82 / 100')).toBeInTheDocument()
    expect(screen.getByText('3', { selector: '.metric-value' })).toBeInTheDocument()
    expect(screen.getByRole('img', { name: /overall review scores for 2 completed reviews/i })).toBeInTheDocument()
    expect(screen.getByRole('img', { name: /severity distribution: 15 findings/i })).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Connect GitHub' })).not.toBeInTheDocument()
  })

  it('shows request failure and allows an explicit retry', async () => {
    fetch.mockResolvedValueOnce(jsonResponse({ code: 'internal_error', message: 'The request could not be completed' }, 500))
    fetch.mockResolvedValueOnce(jsonResponse(emptyOverview))
    renderWithRouter(<Overview />)
    expect(await screen.findByRole('alert')).toHaveTextContent('The service could not complete the request. Try again later.')
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findAllByText('No completed reviews')).toHaveLength(4)
    expect(fetch).toHaveBeenCalledTimes(2)
  })
})
