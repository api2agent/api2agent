import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { resolve, extname } from 'node:path'
import { pathToFileURL } from 'node:url'

const { chromium } = await import(process.argv[2] ? pathToFileURL(resolve(process.argv[2])).href : 'playwright-core')
const root = resolve('website/dist')
const rules = (await readFile(resolve(root, '_headers'), 'utf8')).split(/\r?\n/)
const types = { '.js': 'text/javascript', '.mjs': 'text/javascript', '.css': 'text/css', '.html': 'text/html' }
const site = process.argv[3] || 'https://api2agents.com'
const receiver = site === 'https://api2agents.com' ? 'https://www.api2agents.com' : 'https://api2agents.com'
const id = (await readFile(resolve(root, 'metrics/frame.js'), 'utf8')).match(/const measurement = '(G-[A-Z0-9]{10})'/)[1]
const tag = (await readFile(resolve(root, 'index.html'), 'utf8')).match(/data-google-tag="([^"]+)"/)[1]
assert.match(tag, /^https:\/\/www\.googletagmanager\.com\/(gtm\.js\?id=GTM-[A-Z0-9]+|gtag\/js\?id=G-[A-Z0-9]+)$/)
const tags = []
const errors = []
const browser = await chromium.launch({ channel: 'chrome', headless: true })
try {
  const context = await browser.newContext()
  await context.addInitScript(() => {
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: async () => {} } })
  })
  await context.route('**/*', async route => {
    const url = new URL(route.request().url())
    if (url.href === tag) {
      tags.push(url.href)
      return route.fulfill({ contentType: 'text/javascript', body: 'window.testTag = true' })
    }
    if (url.origin !== site && !(url.origin === receiver && url.pathname.startsWith('/metrics/'))) {
      errors.push(url.origin)
      return route.abort()
    }
    const path = url.pathname.endsWith('/') ? url.pathname + 'index.html' : url.pathname
    if (path.endsWith('index.html') && url.origin === site) {
      const html = await readFile(root + path, 'utf8')
      assert.equal(html.split('googletagmanager.com').length, 2)
      assert.match(html, /<head>\s*<script type="module" src="\/consent.js" data-google-tag=/)
    }
    const headers = {}
    let match = false
    for (const line of rules) {
      if (line.startsWith('/')) match = path.startsWith(line.slice(0, -1))
      if (!match || !line.startsWith('  ')) continue
      const [name, value] = line.trim().split(': ')
      if (name.startsWith('! ')) delete headers[name.slice(2)]
      else headers[name] = value
    }
    return route.fulfill({ path: root + path, contentType: types[extname(path)], headers })
  })
  const page = await context.newPage()
  page.setDefaultTimeout(5000)
  page.on('pageerror', e => errors.push(e.message))
  page.on('console', msg => { if (msg.type() === 'error') console.error(msg.text()) })
  const frame = page.frameLocator('iframe')
  const events = async () => frame.locator('html').evaluate(() => window.dataLayer.map(item => Array.from(item)))
  const waitEvent = async name => {
    const target = page.frames().find(f => f.url() === receiver + '/metrics/')
    await target.waitForFunction(event => window.testTag && window.dataLayer.some(v => v[1] === event), name, { polling: 50 })
  }
  await page.goto(site + '/?secret=SENSITIVE#SENSITIVE')
  await page.locator('[aria-label="Generated source code"]').waitFor()
  assert.equal(tags.length, 0)
  await page.setViewportSize({ width: 320, height: 680 })
  assert.ok(await page.locator('#analytics-consent').evaluate(el => el.scrollWidth <= el.clientWidth))
  await page.click('[data-decline]')
  await page.setViewportSize({ width: 1280, height: 900 })
  await page.reload()
  await page.locator('[aria-label="Generated source code"]').waitFor()
  assert.equal(await page.locator('iframe').count(), 0)
  assert.equal(tags.length, 0)
  await page.click('#analytics-settings')
  await page.click('[data-accept]')
  await page.waitForSelector('iframe', { state: 'attached' })
  await frame.locator('html').waitFor({ state: 'attached' })
  await waitEvent('page_view')
  assert.equal(await page.locator('iframe').isVisible(), false)
  assert.equal(await frame.locator('html').evaluate(() => location.origin), receiver)
  const queue = await events()
  assert.equal(queue[0][0], 'set')
  assert.equal(queue[0][1].send_page_view, false)
  assert.equal(queue[0][1].page_location, 'https://api2agents.com/')
  assert.equal((await events()).filter(e => e[0] === 'event').length, 1)
  assert.equal(await frame.locator('html').evaluate(() => {
    try { return Boolean(parent.document) } catch { return false }
  }), false)
  const editor = page.locator('.source-area')
  await editor.fill((await editor.inputValue()).replace('Status API', 'SENSITIVE'))
  await waitEvent('conversion_completed')
  await page.locator('.protocol-choice label').last().click()
  await page.locator('.languages label').first().click()
  await page.click('[aria-label="Copy code"]')
  await page.click('[aria-label="Download project"]')
  await page.click('.consulting-link')
  await page.click('.quote-close')
  await page.evaluate(() => {
    document.addEventListener('click', e => e.preventDefault(), true)
    document.querySelector('a.support-button').click()
    document.querySelector('.home-actions a.pro-button').click()
  })
  await waitEvent('studio_pro_clicked')
  const data = await events()
  for (const name of ['code_copied', 'project_download', 'consulting_clicked', 'donation_clicked', 'protocol_selected', 'language_selected']) {
    assert.ok(data.some(e => e[1] === name), name)
  }
  assert.ok(!JSON.stringify(data).includes('SENSITIVE'))
  for (const path of ['/cli-mcp/', '/cli-a2a/', '/openapi-to-mcp/', '/openapi-to-a2a/']) {
    await page.goto(site + path)
    await frame.locator('html').waitFor({ state: 'attached' })
    await waitEvent('page_view')
    assert.equal((await events()).find(item => item[0] === 'config')[2].page_location, 'https://api2agents.com' + path)
    if (path.startsWith('/cli-')) {
      await page.click('#install + button')
      await waitEvent('cli_install_copied')
    }
  }
  assert.equal(tags.length, 5)
  const second = await context.newPage()
  await second.goto(site + '/cli-mcp/')
  await second.frameLocator('iframe').locator('html').waitFor({ state: 'attached' })
  await second.frames().find(f => f.url() === receiver + '/metrics/').waitForFunction(() => window.testTag, null, { polling: 50 })
  await context.addCookies(['api2agent_ga', 'api2agent_ga_' + id.slice(2)].map(name => ({
    name, value: 'test', url: receiver + '/metrics/', secure: true
  })))
  assert.equal((await context.cookies()).length, 2)
  await page.click('#analytics-settings')
  await page.click('[data-decline]')
  await page.locator('iframe').waitFor({ state: 'detached' })
  await second.locator('iframe').waitFor({state: 'detached', timeout: 3000})
  assert.equal((await context.cookies()).length, 0)
  await page.goto(site)
  assert.equal(tags.length, 6)
  await page.evaluate(() => localStorage.setItem('api2agent.analytics.v1', JSON.stringify({id: crypto.randomUUID(), until: Date.now() - 1})))
  await page.reload()
  await page.locator('[data-accept]').waitFor()
  assert.equal(tags.length, 6)
  assert.equal(await page.evaluate(() => localStorage.getItem('api2agent.analytics.v1')), null)
  assert.deepEqual(errors, [])
  console.log('Five pages, ten events, isolation, opt-in, refusal and withdrawal verified offline.')
} finally {
  await browser.close()
}
