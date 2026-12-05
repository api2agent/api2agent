import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'

const [directory, playwrightPath, executablePath] = process.argv.slice(2)
const { chromium } = await import(pathToFileURL(playwrightPath))
const { origin, launch, address, credential, source } = JSON.parse(await readFile(join(directory, 'studio.json'), 'utf8'))
assert.equal(new URL(origin).hostname, '127.0.0.1')
assert.equal(new URL(launch).origin, origin)

const browser = await chromium.launch({ executablePath, args: ['--no-proxy-server'] })
try {
  const context = await browser.newContext()
  const page = await context.newPage()
  const attempts = []
  const offOrigin = []
  await context.route('**/*', route => {
    if (new URL(route.request().url()).origin === origin) return route.continue()
    offOrigin.push(new URL(route.request().url()).origin)
    return route.abort()
  })
  page.on('request', request => {
    if (new URL(request.url()).pathname === '/studio/api/verify') attempts.push(request.postDataJSON())
  })
  await page.goto(launch)
  await page.getByRole('heading', { name: 'Import your OpenAPI' }).waitFor()
  await page.locator('input[type="file"]').setInputFiles({ name: 'sandbox-post.yaml', mimeType: 'application/yaml', buffer: Buffer.from(source) })
  await page.getByRole('button', { name: 'Import API', exact: true }).click()
  const next = page.getByRole('button', { name: 'Continue', exact: true })
  await next.click()
  await page.getByRole('radio', { name: /Live/ }).check()
  await page.getByLabel('API environment', { exact: true }).selectOption('sandbox')
  await page.getByLabel('API base URL', { exact: true }).selectOption(address)
  await page.getByRole('checkbox', { name: 'I approve this destination' }).check()
  await page.getByLabel('Access token', { exact: true }).fill(credential)
  await page.getByRole('button', { name: 'Set credential', exact: true }).click()
  await page.getByText('Access token configured', { exact: true }).waitFor()
  assert.equal(await page.getByLabel('Access token', { exact: true }).count(), 0)
  await page.getByRole('button', { name: 'Check connection', exact: true }).click()
  await page.getByText('Connection configured. Access will be checked in Test.', { exact: true }).waitFor()
  await next.click()
  await next.click()
  await page.getByRole('heading', { name: 'Choose what to expose' }).waitFor()
  assert.equal(await page.getByRole('button', { name: 'Select read candidates' }).isDisabled(), true)
  await page.getByRole('checkbox', { name: /submitFixture|POST.*\/fixture/i }).check()
  assert.equal(await next.isDisabled(), true)
  await page.getByRole('checkbox', { name: /I approve this POST for the sandbox only/ }).check()
  await next.click()
  await page.getByRole('heading', { name: 'Test your agent' }).waitFor()
  const protocol = page.getByLabel('Protocol', { exact: true })
  assert.equal(await protocol.getByRole('option', { name: 'Both', exact: true }).count(), 0)
  const input = page.getByLabel(/JSON request body/)
  const run = page.getByRole('button', { name: 'Run test', exact: true })
  const confirmation = page.getByRole('checkbox', { name: /Send one .* POST to/ })
  for (const [chosen, body] of [['MCP', '{"data":"browser-sandbox"}'], ['A2A', 'null']]) {
    await protocol.selectOption(chosen)
    await input.fill(body)
    assert.equal(await run.isDisabled(), true)
    await confirmation.check()
    if (chosen === 'A2A') {
      await page.route('**/studio/api/verify', async route => {
        const response = await route.fetch()
        assert.equal(response.status(), 200)
        assert.equal((await response.json()).status, 'PASSED')
        await route.abort('connectionreset')
      })
      await run.click()
      await page.getByRole('alert').getByText(/Check the sandbox for the outcome before sending another POST/).waitFor()
      assert.equal(await run.isDisabled(), true)
      assert.equal(await page.getByText('Test passed', { exact: true }).count(), 0)
    } else {
      const response = page.waitForResponse(result => new URL(result.url()).pathname === '/studio/api/verify')
      await run.click()
      const report = await (await response).json()
      assert.equal(report.status, 'PASSED', JSON.stringify(report))
      assert.deepEqual(report.body.body, { ok: true })
      await page.getByText('Test passed', { exact: true }).waitFor()
    }
    assert.equal(await confirmation.isChecked(), false)
  }
  assert.deepEqual(attempts.map(({ protocol }) => protocol), ['MCP', 'A2A'])
  assert.deepEqual(attempts.map(({ bodyJson }) => bodyJson), ['{"data":"browser-sandbox"}', 'null'])
  assert.ok(attempts.every(({ confirmedPost, confirmationId }) => confirmedPost && /^[a-f0-9-]{36}$/.test(confirmationId)))
  assert.notEqual(attempts[0].confirmationId, attempts[1].confirmationId)
  assert.equal(await page.getByRole('button', { name: 'Export deployment' }).isDisabled(), true)
  assert.deepEqual(await page.evaluate(() => [localStorage.length, sessionStorage.length]), [0, 0])
  assert.deepEqual(offOrigin, [])
  process.stdout.write('Sandbox POST browser workflow passed with one MCP call and one separately confirmed A2A call.\n')
} finally {
  await browser.close()
}
