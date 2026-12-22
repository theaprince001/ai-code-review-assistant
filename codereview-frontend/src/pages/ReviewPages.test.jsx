import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import { Route, Routes } from 'react-router-dom'
import ReviewList from './ReviewList.jsx'
import ReviewDetail from './ReviewDetail.jsx'
import { jsonResponse, renderWithRouter } from '../test/helpers.jsx'

const historyPage = (page = 0) => ({
  items: [{ jobId: 31, reviewId: 74, repositoryName: 'acme/api', pullRequestNumber: 12, pullRequestTitle: 'Harden session handling', reviewedCommitSha: 'abc123def456', overallScore: 82, qualityScore: 86, securityScore: 80, maintainabilityScore: 80, processingStatus: 'COMPLETED', publicationStatus: 'PENDING', createdAt: '2026-03-01T12:00:00', completedAt: '2026-03-01T12:10:00' }],
  page, size: 20, totalItems: 25, totalPages: 2,
})

const review = {
  reviewId: 74, jobId: 31, repositoryName: 'acme/api', pullRequestNumber: 12, pullRequestTitle: 'Harden session handling', reviewedCommitSha: 'abc123def4567890',
  summary: 'Review summary with <img src=x onerror=alert(1)> as untrusted text.', riskSummary: 'Check permission boundaries.', qualityScore: 86, securityScore: 80, maintainabilityScore: 80, overallScore: 82,
  processingStatus: 'COMPLETED', publicationStatus: 'PARTIAL', publicationAttempts: 2, createdAt: '2026-03-01T12:00:00', completedAt: '2026-03-01T12:10:00', publishedAt: null,
  findingsByFile: [
    { filePath: 'src/auth/Session.java', findings: [
      { id: 1, title: 'Validate the requested owner', description: 'A caller can select another user.', severity: 'HIGH', category: 'SECURITY', source: 'AI', lineNumber: 42 },
      { id: 2, title: 'Replace the temporary branch', description: 'Use a clearer branch.', severity: 'LOW', category: 'MAINTAINABILITY', source: 'STATIC_ANALYSIS', lineNumber: 58 },
    ] },
    { filePath: 'src/api/Client.java', findings: [
      { id: 3, title: 'Avoid broad retry behavior', description: 'A mutation could be repeated.', severity: 'MEDIUM', category: 'CODE_QUALITY', source: 'BOTH', lineNumber: null },
    ] },
  ],
}

describe('review history and detail', () => {
  beforeEach(() => vi.stubGlobal('fetch', vi.fn()))

  it('shows processing and publication as separate states and uses backend pagination', async () => {
    fetch.mockImplementation(async (url) => {
      if (new URL(url).pathname === '/api/reviews') return jsonResponse(historyPage())
      if (new URL(url).pathname === '/api/repositories') return jsonResponse({ items: [{ id: 6, fullName: 'acme/api' }], page: 0, size: 100, totalItems: 1, totalPages: 1 })
      throw new Error(`Unexpected request ${url}`)
    })
    renderWithRouter(<Routes><Route path="/reviews" element={<ReviewList />} /></Routes>, ['/reviews'])
    expect(await screen.findByRole('link', { name: 'Harden session handling' })).toBeInTheDocument()
    expect(screen.getByText('Analysis complete', { selector: '.status-badge' })).toBeInTheDocument()
    expect(screen.getByText('Not published yet')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Filter by processing status'), { target: { value: 'COMPLETED' } })
    await waitFor(() => expect(fetch.mock.calls.some(([url]) => String(url).includes('status=COMPLETED'))).toBe(true))
    await screen.findByRole('button', { name: 'Next' })
    fireEvent.click(screen.getByRole('button', { name: 'Next' }))
    await waitFor(() => expect(fetch.mock.calls.some(([url]) => String(url).includes('page=1'))).toBe(true))
  })

  it('groups findings, filters them and renders untrusted summary content as text only', async () => {
    fetch.mockResolvedValue(jsonResponse(review))
    renderWithRouter(<Routes><Route path="/reviews/:reviewId" element={<ReviewDetail />} /></Routes>, ['/reviews/74'])
    expect(await screen.findByRole('heading', { name: 'Harden session handling' })).toBeInTheDocument()
    expect(screen.getByText('Review summary with <img src=x onerror=alert(1)> as untrusted text.')).toBeInTheDocument()
    expect(screen.getByText('Automated findings are review signals; verify them against the pull request.')).toBeInTheDocument()
    expect(document.querySelector('img')).toBeNull()
    expect(screen.getByText('3 / 3')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /src\/auth\/Session\.java/ })).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('Filter by severity'), { target: { value: 'HIGH' } })
    expect(screen.getByText('1 / 3')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Validate the requested owner' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Replace the temporary branch' })).not.toBeInTheDocument()
  })
})
