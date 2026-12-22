import { describe, expect, it } from 'vitest'
import { formatDate, githubPullRequestUrl, scoreText } from './format.js'

describe('review formatting helpers', () => {
  it('creates GitHub links only for a valid repository path and pull request number', () => {
    expect(githubPullRequestUrl('northstar/platform-api', 214))
      .toBe('https://github.com/northstar/platform-api/pull/214')
    expect(githubPullRequestUrl('javascript:alert(1)/payload', 214)).toBeNull()
    expect(githubPullRequestUrl('northstar/platform-api', 0)).toBeNull()
  })

  it('shows missing or malformed backend values without inventing data', () => {
    expect(formatDate(null)).toBe('Not available')
    expect(formatDate('not-a-date')).toBe('Not available')
    expect(scoreText(null)).toBe('—')
    expect(scoreText(Number.NaN)).toBe('—')
  })
})
