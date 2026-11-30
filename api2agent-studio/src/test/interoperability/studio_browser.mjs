import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'

const [directory, playwrightPath, executablePath] = process.argv.slice(2)
const { chromium } = await import(pathToFileURL(playwrightPath))
const { origin, launch } = JSON.parse(await readFile(join(directory, 'studio.json'), 'utf8'))
const local = new URL(origin)
assert.equal(local.hostname, '127.0.0.1')
assert.equal(new URL(launch).origin, origin)

const browser = await chromium.launch({ executablePath, args: ['--no-proxy-server'] })
try {
  const context = await browser.newContext({ viewport: { width: 1440, height: 1024 }, acceptDownloads: true })
  const page = await context.newPage()
  const pageErrors = []
  const outbound = []
  page.on('pageerror', error => pageErrors.push(error.message))
  await context.route('**/*', route => {
    if (new URL(route.request().url()).origin === origin) return route.continue()
    outbound.push(new URL(route.request().url()).origin)
    return route.abort()
  })
  const visitor = await context.newPage()
  await visitor.goto(origin + '/studio/')
  await visitor.getByRole('heading', { name: 'Open your local Studio' }).waitFor()
  await visitor.close()
  await page.goto(launch)
  await page.getByRole('heading', { name: 'API workspace' }).waitFor()
  assert.equal(new URL(page.url()).hash, '')
  const cookies = await context.cookies()
  assert.equal(cookies.length, 1)
  assert.equal(cookies[0].httpOnly, true)
  assert.equal(cookies[0].sameSite, 'Strict')

  await page.getByRole('button', { name: 'Load demo fixture' }).click()
  await page.getByRole('radio', { name: 'Select getProduct' }).waitFor()
  await page.getByRole('button', { name: 'Continue to connection' }).click()
  await page.getByRole('checkbox', { name: 'I confirm this operation can be called without upstream authentication.' }).check()
  await page.getByRole('button', { name: 'Continue to protocols' }).click()
  assert.equal(await page.getByLabel('Approved resource path').inputValue(), '/products/p-1')
  await page.getByRole('button', { name: 'Continue to permissions' }).click()
  assert.equal(await page.getByLabel('Allowed response fields').inputValue(), '/id')
  await page.getByRole('button', { name: 'Approve operation' }).click()

  const report = page.getByRole('table').last()
  await page.getByRole('button', { name: 'Inspect protocols' }).click()
  await page.getByText('MCP tool schema', { exact: true }).waitFor()
  await page.getByText('A2A Agent Card', { exact: true }).waitFor()
  await page.getByLabel('Protocol', { exact: true }).selectOption('MCP')
  await page.getByRole('button', { name: 'Run mock verification' }).click()
  await report.getByRole('row', { name: /getProduct MCP MOCK PASSED/ }).waitFor()
  await page.getByLabel('Protocol', { exact: true }).selectOption('A2A')
  await page.getByRole('button', { name: 'Run mock verification' }).click()
  await report.getByRole('row', { name: /getProduct A2A MOCK PASSED/ }).waitFor()
  assert.equal(await report.getByText('UNTESTED', { exact: true }).count(), 2)
  const result = page.getByRole('region', { name: 'Invocation result' })
  assert.ok((await result.innerText()).includes('p-1'))
  assert.ok(!(await result.innerText()).includes('Sample product'))

  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Download configuration' }).click()
  const file = await (await download).path()
  const configuration = await readFile(file, 'utf8')
  assert.match(JSON.parse(configuration).digest, /^[a-f0-9]{64}$/)
  assert.ok(!configuration.includes('memory:') && !configuration.includes('csrf'))
  assert.deepEqual(await page.evaluate(() => [localStorage.length, sessionStorage.length]), [0, 0])
  await page.screenshot({ path: join(directory, 'desktop.png'), fullPage: true })
  await page.setViewportSize({ width: 390, height: 844 })
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
  await page.screenshot({ path: join(directory, 'mobile.png'), fullPage: true })

  await page.getByRole('button', { name: 'Sign out' }).click()
  await page.getByRole('heading', { name: 'Open your local Studio' }).waitFor()
  assert.equal((await page.request.get(origin + '/studio/api/state')).status(), 401)
  assert.deepEqual(pageErrors, [])
  assert.deepEqual(outbound, [])
  process.stdout.write('Studio Chromium flow passed for MCP and A2A.\n')
} finally {
  await browser.close()
}
