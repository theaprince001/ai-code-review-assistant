import { expect, test } from '@playwright/test'
import { mockApi, reviewDetail, signIn, user } from './fixtures.js'

test('sign in, navigate to the review workspace and sign out', async ({ page }) => {
  await mockApi(page)
  await signIn(page)
  await expect(page).toHaveTitle('Overview | Patchvane')
  await expect(page.getByText(user.email)).toBeVisible()
  await expect(page.getByText('14', { exact: true }).first()).toBeVisible()
  await page.getByRole('link', { name: 'Repositories' }).click()
  await expect(page).toHaveTitle('Repositories | Patchvane')
  await expect(page.getByRole('heading', { name: 'Registered repositories' })).toBeVisible()
  await page.getByRole('link', { name: 'northstar/platform-api' }).click()
  await expect(page).toHaveTitle('Repository details | Patchvane')
  await expect(page.getByRole('heading', { name: 'northstar/platform-api' })).toBeVisible()
  await page.getByRole('link', { name: 'Reviews', exact: true }).click()
  await expect(page).toHaveTitle('Reviews | Patchvane')
  await expect(page.getByRole('heading', { name: 'All review jobs' })).toBeVisible()
  await expect(page.getByRole('table').getByText('Analysis complete')).toBeVisible()
  await expect(page.getByRole('table').getByText('Partially published')).toBeVisible()
  await page.getByRole('link', { name: 'Settings', exact: true }).click()
  await expect(page).toHaveTitle('Settings | Patchvane')
  await expect(page.getByText('Sign in again after reloading the page or closing this tab.')).toBeVisible()
  await expect(page.getByText(/bearer token|session storage|access token held in memory|jwt|refresh token/i)).toHaveCount(0)
  await page.getByRole('button', { name: 'Replace token' }).click()
  await expect(page.getByText('The token is sent to Patchvane, encrypted before storage, and cleared from the form on submit.')).toBeVisible()
  await page.getByRole('button', { name: 'Cancel' }).click()
  await page.getByRole('button', { name: 'Sign out' }).click()
  await expect(page.getByRole('heading', { name: /sign in to your workspace/i })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Better code starts with a better review.' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Claim an existing account' })).toBeVisible()
  await expect(page.getByText(/review workspace \/ v1|access tokens remain in memory/i)).toHaveCount(0)
  await expect(page).toHaveTitle('Sign in | Patchvane')
})

test('review finding filters work and untrusted model text is not interpreted as HTML', async ({ page }) => {
  await mockApi(page)
  await signIn(page)
  await page.getByRole('link', { name: 'Reviews', exact: true }).click()
  await page.getByRole('link', { name: 'Harden repository access checks' }).click()
  await expect(page).toHaveTitle('Review details | Patchvane')
  await expect(page.getByRole('heading', { name: 'Findings' })).toBeVisible()
  await expect(page.getByText('8 / 8')).toBeVisible()
  await page.getByLabel('Filter by severity').selectOption('HIGH')
  await expect(page.getByText('2 / 8')).toBeVisible()
  await expect(page.locator('img')).toHaveCount(0)
})

test('file navigation reaches findings and long review content stays within narrow layouts', async ({ page }) => {
  const longTitle = 'Clarify ownership checks and preserve review history '.repeat(4)
  const longPath = `src/${'nested/'.repeat(12)}RepositoryAccessController.java`
  const reviewDetails = {
    ...reviewDetail,
    repositoryName: `${'platform-team-'.repeat(5)}service-${'gateway-'.repeat(4)}api`,
    pullRequestTitle: longTitle,
    reviewedCommitSha: 'a'.repeat(40),
    findingsByFile: [{
      filePath: longPath,
      findings: [{
        id: 99,
        title: 'Verify the owner before returning repository data',
        description: 'Review this authorization branch carefully. '.repeat(12),
        severity: 'HIGH',
        category: 'SECURITY',
        source: 'AI',
        lineNumber: 214,
      }],
    }],
  }
  await mockApi(page, { reviewDetails })
  await signIn(page)
  await page.getByRole('link', { name: 'Reviews', exact: true }).click()
  await page.getByRole('link', { name: 'Harden repository access checks' }).click()
  await expect(page.locator('.review-detail-header h1')).toContainText(longTitle.trim())
  await page.setViewportSize({ width: 375, height: 812 })

  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  const firstFileHeading = page.locator('.file-section .file-heading').first()
  await page.locator('.file-nav-item').first().click()
  await expect(firstFileHeading).toBeInViewport()

  for (const width of [375, 768, 1024, 1440]) {
    await page.setViewportSize({ width, height: 900 })
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth)
    expect(overflow, `Long review content does not overflow at ${width}px`).toBe(false)
  }
})

test('the mobile navigation opens accessibly and the review view does not overflow', async ({ page }) => {
  await mockApi(page)
  await page.setViewportSize({ width: 375, height: 812 })
  await signIn(page)
  const menu = page.getByRole('button', { name: 'Toggle navigation' })
  await expect(menu).toHaveAttribute('aria-expanded', 'false')
  await menu.click()
  await expect(menu).toHaveAttribute('aria-expanded', 'true')
  await page.getByRole('link', { name: 'Reviews', exact: true }).click()
  await page.getByRole('link', { name: 'Harden repository access checks' }).click()
  for (const width of [375, 768, 1024, 1440]) {
    await page.setViewportSize({ width, height: 900 })
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth)
    expect(overflow, `No horizontal overflow at ${width}px`).toBe(false)
  }
})

test('mobile navigation is keyboard reachable and returns focus when dismissed', async ({ page }) => {
  await mockApi(page)
  await page.setViewportSize({ width: 375, height: 812 })
  await signIn(page)
  await page.evaluate(() => document.activeElement.blur())
  await page.keyboard.press('Tab')

  const menu = page.getByRole('button', { name: 'Toggle navigation' })
  await expect(menu).toBeFocused()
  const outline = await menu.evaluate((element) => getComputedStyle(element).outlineStyle)
  expect(outline).toBe('solid')

  await menu.click()
  const firstNavigationLink = page.getByRole('navigation', { name: 'Primary navigation' }).getByRole('link').first()
  await expect(firstNavigationLink).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(menu).toHaveAttribute('aria-expanded', 'false')
  await expect(menu).toBeFocused()
})
