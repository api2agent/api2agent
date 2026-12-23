import assert from 'node:assert/strict'
import { pathToFileURL } from 'node:url'
import { join } from 'node:path'
import { readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'

const [url, playwright, executablePath, output, petstore] = process.argv.slice(2)
const { chromium } = await import(pathToFileURL(playwright))
const { strFromU8, unzipSync } = createRequire(new URL('../../../web/package.json', import.meta.url))('fflate')
const browser = await chromium.launch({ executablePath })
try {
  const page = await browser.newPage()
  const requests = []
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  await page.goto(url)
  await page.locator('.code-surface').waitFor({ timeout: 10000 })
  await page.route('**/*', route => {
    requests.push(new URL(route.request().url()).pathname)
    return route.abort()
  })
  const studio = page.getByRole('link', { name: 'Studio Pro' })
  assert.equal(await studio.count(), 1)
  assert.equal(await studio.getAttribute('href'), 'https://studio.api2agents.com/studio/')
  assert.equal(await page.getByText('Runs in your browser').count(), 0)
  const contact = page.locator('footer').getByRole('link', { name: 'Contact us' })
  assert.equal(await contact.getAttribute('href'), 'mailto:support@api2agents.com')
  const agents = page.locator('.agent-scene img')
  assert.ok(await agents.evaluate(image => image.complete && image.naturalWidth > 0))
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  assert.equal(await agents.evaluate(image => getComputedStyle(image).animationName), 'agent-closeup')
  await page.emulateMedia({ reducedMotion: 'reduce' })
  assert.equal(await agents.evaluate(image => getComputedStyle(image).animationName), 'none')
  const support = page.getByRole('link', { name: 'Support API2Agent' })
  assert.equal(await support.count(), 1)
  assert.equal(await support.getAttribute('href'), 'https://buy.stripe.com/9B6aEQgGv6Bn763avGdIA00')
  assert.equal(await support.getAttribute('target'), '_blank')
  assert.equal(await support.getAttribute('rel'), 'noopener noreferrer')
  const consulting = page.locator('header').getByRole('button', { name: 'Talk to an A2A expert' })
  const guide = page.locator('.protocol-rail').getByRole('link', { name: 'CLI', exact: true })
  await consulting.click({ timeout: 3000 })
  await page.getByText('support@api2agents.com', { exact: true }).waitFor()
  await page.keyboard.press('Escape')
  const source = page.getByRole('textbox', { name: 'OpenAPI document' })
  const example = await source.inputValue()
  const spec = JSON.parse(example)
  spec.paths = { '/orders/{id}': { get: { ...spec.paths['/health'].get, operationId: 'lookupOrder',
    parameters: [{ name: 'id', in: 'path', required: true, schema: { type: 'integer' } }] } } }
  await source.fill(JSON.stringify(spec))
  for (const protocol of ['A2A', 'MCP']) {
    await page.getByRole('radio', { name: protocol, exact: true }).check()
    assert.equal(await guide.getAttribute('href'), '/cli-' + protocol.toLowerCase() + '/')
    for (const language of ['Java', 'Python', 'Node.js', 'go', 'dotnet', 'rust']) {
      if (language === language.toLowerCase()) await page.getByLabel('More languages').selectOption(language)
      else await page.getByRole('radio', { name: language, exact: true }).check()
      const preview = page.locator('.code-surface').filter({ hasText: 'lookupOrder' })
      await preview.waitFor()
      const download = page.waitForEvent('download')
      await page.getByRole('button', { name: 'Download project' }).click()
      const file = await download
      const path = join(output, file.suggestedFilename())
      await file.saveAs(path)
      const entries = unzipSync(await readFile(path))
      const sources = Object.values(entries).map(data => strFromU8(data))
      assert.ok(sources.includes(await preview.textContent()))
      assert.doesNotMatch(sources.join(''), /@@[A-Z_]+@@/)
      assert.ok(entries['README.md'])
      assert.match(strFromU8(entries['request.json']), /lookupOrder/)
    }
  }
  await page.getByLabel('OpenAPI file').setInputFiles({ name: 'spec.yaml', mimeType: 'text/yaml',
    buffer: Buffer.from("openapi: 3.0.3\ninfo: {title: Public, version: '1'}\npaths:\n  /ping:\n    get:\n      operationId: publicPing\n      responses:\n        '204': {description: OK}\n") })
  await page.locator('.code-surface').filter({ hasText: 'publicPing' }).waitFor()
  for (const ref of ['https://example.test/file', '#/paths/~1orders~1{id}/get/parameters/0/schema']) {
    spec.paths['/orders/{id}'].get.parameters[0].schema = { $ref: ref }
    await source.fill(JSON.stringify(spec))
    await page.locator('.code-empty').filter({ hasText: /unavailable|No available/ }).waitFor()
    assert.ok(await page.getByRole('button', { name: 'Download project' }).isDisabled())
  }
  if (petstore) {
    await source.fill(await readFile(petstore, 'utf8'))
    await page.getByText('19 discovered · 19 available · 0 excluded').waitFor({ timeout: 5000 })
    for (const option of await page.getByLabel('Example operation').locator('option').all()) {
      const id = await option.getAttribute('value')
      await page.getByLabel('Example operation').selectOption(id)
      await page.locator('.code-surface').filter({ hasText: id }).waitFor()
    }
  }
  for (const width of [320, 390, 540, 768, 1440]) {
    await page.setViewportSize({ width, height: 900 })
    for (const item of [support, studio, agents, contact, consulting, guide]) assert.ok(await item.isVisible())
    await page.waitForFunction(() => document.documentElement.scrollWidth <= innerWidth, undefined, { timeout: 2000 })
  }
  assert.deepEqual(errors, [])
  assert.deepEqual(requests, [])
  console.log('Offline browser conversion, archives, contact, input rejection and layout passed.')
} finally {
  await browser.close()
}
