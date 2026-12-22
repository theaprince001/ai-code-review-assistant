import { mkdir } from 'node:fs/promises'
import { resolve } from 'node:path'
import process from 'node:process'
import { expect, test } from '@playwright/test'
import { mockApi, signIn } from './fixtures.js'

const screenshots = resolve(process.cwd(), 'artifacts', 'screenshots')

test('captures the requested interface views with synthetic API responses', async ({ page }) => {
  await mkdir(screenshots, { recursive: true })
  await mockApi(page)
  await page.setViewportSize({ width: 1440, height: 1000 })

  await page.goto('/login')
  await expect(page.getByRole('heading', { name: /sign in to your workspace/i })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Better code starts with a better review.' })).toBeVisible()
  await expect(page.getByText('Review pull requests, identify potential issues, and track code quality.')).toBeVisible()
  await expect(page.getByText(/welcome back|pick up where your code reviews left off/i)).toHaveCount(0)
  await page.screenshot({ path: resolve(screenshots, '01-login.png'), fullPage: true })

  await page.goto('/register')
  await expect(page).toHaveTitle('Create an account | Patchvane')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '09-registration.png'), fullPage: true })

  await page.goto('/claim-legacy')
  await expect(page).toHaveTitle('Claim an existing account | Patchvane')
  await expect(page.getByRole('heading', { name: 'Claim your existing account' })).toBeVisible()
  await expect(page.getByText(/new to patchvane/i)).toHaveCount(0)
  await page.screenshot({ path: resolve(screenshots, '10-account-claim.png'), fullPage: true })

  await signIn(page)
  await page.screenshot({ path: resolve(screenshots, '02-dashboard.png'), fullPage: true })

  await page.getByRole('link', { name: 'Settings' }).click()
  await expect(page.getByRole('heading', { name: 'Profile' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '03-settings.png'), fullPage: true })

  await page.getByRole('link', { name: 'Repositories' }).click()
  await expect(page.getByRole('heading', { name: 'Registered repositories' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '04-repositories.png'), fullPage: true })

  await page.getByRole('link', { name: 'northstar/platform-api' }).first().click()
  await expect(page.getByRole('heading', { name: 'Webhook setup' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '05-repository-detail.png'), fullPage: true })

  await page.getByRole('link', { name: 'Reviews', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'All review jobs' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '06-review-history.png'), fullPage: true })

  await page.getByRole('link', { name: 'Harden repository access checks' }).click()
  await expect(page.getByRole('heading', { name: 'Findings' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '07-review-detail.png'), fullPage: true })

  await page.setViewportSize({ width: 375, height: 812 })
  await page.getByRole('button', { name: 'Toggle navigation' }).click()
  await page.getByRole('link', { name: 'Overview' }).click()
  await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible()
  await page.screenshot({ path: resolve(screenshots, '08-mobile-dashboard.png'), fullPage: true })
})
