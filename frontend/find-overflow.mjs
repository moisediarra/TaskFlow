import { chromium } from '@playwright/test'
import fs from 'node:fs'
const env = Object.fromEntries(fs.readFileSync('../.env', 'utf8').split(/\r?\n/).filter((l) => l.includes('=') && !l.startsWith('#')).map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]))
const browser = await chromium.launch()
const page = await (await browser.newContext({ viewport: { width: 375, height: 812 } })).newPage()
await page.goto('http://localhost:8090/')
await page.locator('#username').waitFor({ timeout: 30000 })
await page.locator('#username').fill(env.APP_BOOTSTRAP_ADMIN_EMAIL)
await page.locator('#password').fill(env.APP_BOOTSTRAP_ADMIN_PASSWORD)
await page.getByRole('button', { name: /sign in/i }).click()
await page.waitForURL(/\/management/, { timeout: 30000 })
await page.waitForLoadState('networkidle')
const info = await page.evaluate(() => {
  const docWidth = document.documentElement.clientWidth
  const out = []
  for (const el of document.querySelectorAll('*')) {
    const r = el.getBoundingClientRect()
    if (r.right > docWidth + 0.5 && r.width > 0) {
      out.push({ tag: el.tagName.toLowerCase(), cls: (el.className?.baseVal ?? el.className ?? '').toString().slice(0, 90),
                 right: Math.round(r.right), width: Math.round(r.width), text: (el.textContent || '').trim().slice(0, 40) })
    }
  }
  return { docWidth, scrollWidth: document.documentElement.scrollWidth, offenders: out.slice(0, 12) }
})
console.log(JSON.stringify(info, null, 1))
await browser.close()
