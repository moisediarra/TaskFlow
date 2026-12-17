import { expect, type Browser, type Page } from '@playwright/test'

export const PASSWORD = 'E2e-pass-1234'
export const RUN = Date.now().toString(36)

export function emailFor(name: string) {
  return `${name.toLowerCase().replace(/\s+/g, '.')}.${RUN}@e2e.test`
}

/** Content-Security-Policy violations reported by any page opened through newPage (the nginx build sends a CSP). */
export const cspViolations: string[] = []

export async function newPage(browser: Browser) {
  const context = await browser.newContext()
  const page = await context.newPage()
  page.on('console', (message) => {
    if (message.type() === 'error' && message.text().includes('Content Security Policy')) cspViolations.push(message.text())
  })
  return page
}

/**
 * Signing in and registering happen on Keycloak's own pages, which TaskFlow redirects to. Its field ids
 * (#username, #password, #firstName…) are the same across its themes, so they are what these helpers use.
 */
const SIGN_IN_FORM = '#username'

/** The app's own shell, which it renders only once somebody is signed in. */
const appShell = (page: Page) => page.getByRole('link', { name: 'TaskFlow home' })

/**
 * On every load the app asks Keycloak, in a hidden frame, whether this browser already has a session, and
 * sends it on to the sign-in page when it does not. Waiting for whichever of those two ends arrives is the
 * only reliable gate: the app's loading screen is briefly absent before it has even started.
 */
async function settled(page: Page) {
  await Promise.any([
    page.locator(SIGN_IN_FORM).waitFor({ state: 'visible', timeout: 30_000 }),
    appShell(page).waitFor({ state: 'visible', timeout: 30_000 }),
  ]).catch(() => {
    throw new Error(`Neither the sign-in page nor the app appeared at ${page.url()}`)
  })
}

/** True while the browser is sitting on the Keycloak sign-in page. */
async function awaitingSignIn(page: Page) {
  return page.locator(SIGN_IN_FORM).isVisible().catch(() => false)
}

/** Waits until Keycloak has handed the browser back to TaskFlow. */
async function expectSignedIn(page: Page) {
  await expect(appShell(page)).toBeVisible({ timeout: 30_000 })
  await expect(page).not.toHaveURL(/\/auth\/realms\//)
}

/** Creates an account through Keycloak's registration page; the new user ends up signed in. */
export async function register(page: Page, name: string, email: string, password = PASSWORD) {
  const [firstName, ...rest] = name.split(' ')
  await page.goto('/')
  await settled(page)
  await expect(page.locator(SIGN_IN_FORM)).toBeVisible()
  await page.getByRole('link', { name: /register/i }).click()
  await page.locator('#firstName').fill(firstName)
  await page.locator('#lastName').fill(rest.join(' ') || firstName)
  await page.locator('#email').fill(email)
  await page.locator('#password').fill(password)
  await page.locator('#password-confirm').fill(password)
  await page.getByRole('button', { name: /^register$/i }).click()
  await expectSignedIn(page)
}

/** Signs in through Keycloak. A browser that already has a session is simply let through. */
export async function login(page: Page, email: string, password = PASSWORD, path = '/') {
  await page.goto(path)
  await settled(page)
  if (await awaitingSignIn(page)) {
    await page.locator('#username').fill(email)
    await page.locator('#password').fill(password)
    await page.getByRole('button', { name: /sign in/i }).click()
  }
  await expectSignedIn(page)
}

/** Credentials Keycloak refuses leave the browser on its sign-in page, never inside TaskFlow. */
export async function expectSignInRefused(browser: Browser, email: string, password: string) {
  const page = await newPage(browser)
  await page.goto('/')
  await settled(page)
  await expect(page.locator(SIGN_IN_FORM)).toBeVisible()
  await page.locator('#username').fill(email)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name: /sign in/i }).click()
  await expect(page.locator(SIGN_IN_FORM)).toBeVisible()
  await expect(page).toHaveURL(/\/auth\/realms\//)
  await page.context().close()
}

/** Creates a project from the Projects page and returns its id. */
export async function createProject(page: Page, name: string) {
  await page.goto('/projects')
  await page.getByRole('button', { name: /New project|Create Project/ }).first().click()
  await page.getByLabel('Name').fill(name)
  await page.getByRole('button', { name: 'Create project' }).click()
  await expect(page).toHaveURL(/\/projects\/[0-9a-f-]{36}$/)
  return page.url().split('/').pop()!
}

export async function addMember(page: Page, projectId: string, email: string, name: string) {
  await page.goto(`/projects/${projectId}/settings`)
  await page.getByLabel('Email').fill(email)
  await page.getByRole('button', { name: 'Add member' }).click()
  await expect(page.getByRole('button', { name: `Remove ${name}` })).toBeVisible()
}

export async function createTaskIn(page: Page, projectId: string, column: string, title: string) {
  await page.goto(`/projects/${projectId}`)
  await page.getByRole('button', { name: `Add a task to ${column}` }).click()
  await page.getByLabel('Title').fill(title)
  await page.getByRole('button', { name: 'Create task' }).click()
  await expect(column_(page, column).getByText(title)).toBeVisible()
}

export function column_(page: Page, column: string) {
  return page.getByRole('region', { name: `${column} column` })
}

export function card(page: Page, title: string) {
  return page.getByRole('button', { name: new RegExp(`^${title.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\.`) })
}

/** Picks an option of a labelled Radix select. */
export async function choose(page: Page, label: string, option: string) {
  await page.getByRole('combobox', { name: label }).click()
  await page.getByRole('option', { name: option, exact: true }).click()
}

/** Changes a task's status from its sheet, then checks the card landed in that column once the sheet is closed. */
export async function setStatus(page: Page, title: string, column: string) {
  await card(page, title).click()
  await choose(page, 'Status', column)
  await expect(page.getByRole('combobox', { name: 'Status' })).toHaveText(column)
  await page.keyboard.press('Escape')
  await expect(column_(page, column).getByText(title)).toBeVisible()
}
