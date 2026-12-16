import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'

const [directory, playwrightPath, executablePath, axePath] = process.argv.slice(2)
const { chromium } = await import(pathToFileURL(playwrightPath))
const { origin, launch, sandbox } = JSON.parse(await readFile(join(directory, 'studio.json'), 'utf8'))
assert.equal(new URL(origin).hostname, '127.0.0.1')
assert.equal(new URL(launch).origin, origin)

const browser = await chromium.launch({ executablePath, args: ['--no-proxy-server'] })
try {
  const context = await browser.newContext({ viewport: { width: 1440, height: 950 }, acceptDownloads: true })
  const page = await context.newPage()
  const pageErrors = []
  const outbound = []
  page.on('pageerror', error => pageErrors.push(error.message))
  await context.route('**/*', route => {
    if (new URL(route.request().url()).origin === origin) return route.continue()
    outbound.push(new URL(route.request().url()).origin)
    return route.abort()
  })
  const axeSource = axePath ? await readFile(axePath, 'utf8') : undefined
  const accessibility = []

  async function screen(name, heading, focused = true) {
    const title = page.getByRole('heading', { name: heading, exact: true })
    await title.waitFor()
    if (focused) await page.waitForFunction(() => document.activeElement?.id === 'stage-title')
    for (const width of [1440, 768, 390]) {
      await page.setViewportSize({ width, height: 950 })
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
      if (width !== 768) await page.screenshot({ path: join(directory, `${name}-${width}.png`), fullPage: true })
      if (axeSource && width === 1440) {
        await page.evaluate(axeSource)
        const violations = await page.evaluate(async () => (await window.axe.run({
          runOnly: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa'],
        })).violations.map(entry => ({ id: entry.id, targets: entry.nodes.map(node => node.target) })))
        accessibility.push({ screen: name, violations })
        assert.deepEqual(violations, [], `${name} accessibility checks`)
      }
    }
    await page.setViewportSize({ width: 1440, height: 950 })
  }

  const visitor = await context.newPage()
  await visitor.goto(origin + '/studio/')
  await visitor.getByRole('heading', { name: 'Open your local Studio' }).waitFor()
  await visitor.getByRole('link', { name: 'Back to converter' }).click()
  await visitor.getByRole('heading', { name: 'Turn an API into an agent', exact: true }).waitFor()
  await visitor.goto(origin + '/studio/payment#payment-complete')
  await visitor.getByRole('link', { name: 'Back to converter' }).click()
  await visitor.getByRole('heading', { name: 'Turn an API into an agent', exact: true }).waitFor()
  await visitor.close()
  await page.goto(new URL('/' + new URL(launch).hash, origin).href)
  const generated = page.getByLabel('Generated source code', { exact: true })
  await generated.waitFor()
  assert.equal(Math.round((await page.locator('.home-header').boundingBox()).height), 56)
  const star = page.getByRole('link', { name: 'Star API2Agent on GitHub' })
  await star.waitFor()
  assert.equal(await star.getAttribute('href'), 'https://github.com/api2agent/api2agent')
  await page.getByRole('button', { name: 'Reject optional', exact: true }).click()
  assert.equal((await context.cookies()).find(cookie => cookie.name === 'api2agent_cookie_preference')?.value, 'rejected')
  await page.getByRole('button', { name: 'Cookie settings', exact: true }).click()
  await page.getByRole('button', { name: 'Accept cookies', exact: true }).click()
  assert.equal((await context.cookies()).find(cookie => cookie.name === 'api2agent_cookie_preference')?.value, 'accepted')
  await screen('00-converter', 'Turn an API into an agent', false)
  const source = page.getByRole('textbox', { name: 'OpenAPI document' })
  const originalSource = await source.inputValue()
  const originalCode = await generated.textContent()
  const consulting = page.getByRole('button', { name: 'A2A consulting for teams' })
  assert.ok(await consulting.isVisible(), 'The homepage offers A2A consulting')
  await consulting.focus()
  await page.keyboard.press('Enter')
  const quote = page.getByRole('dialog', { name: 'Request an A2A quote' })
  await quote.waitFor()
  const company = quote.getByRole('textbox', { name: 'Company' })
  const goal = quote.getByRole('textbox', { name: 'What should agents be able to do?' })
  const copyRequest = quote.getByRole('button', { name: 'Copy request' })
  assert.ok(await copyRequest.isDisabled())
  await company.fill('Example & Co.')
  await goal.fill('   ')
  assert.ok(await copyRequest.isDisabled())
  assert.equal(await quote.locator('a[href^="mailto:"]').count(), 0)
  await goal.fill('Check stock in São Paulo?\n#42 &bcc=ignored@example.test')
  await screen('00-consulting', 'Request an A2A quote', false)
  const draft = quote.getByRole('link', { name: 'Open email draft' })
  const mail = new URL(await draft.getAttribute('href'))
  assert.equal(mail.protocol, 'mailto:')
  assert.equal(mail.pathname, 'support@api2agents.com')
  assert.deepEqual([...mail.searchParams.keys()], ['subject', 'body'])
  assert.equal(mail.searchParams.get('subject'), 'A2A integration quote')
  const body = mail.searchParams.get('body')
  assert.match(body, /Turnkey integration/)
  assert.ok(body.includes('Example & Co.'))
  assert.ok(body.replaceAll('\r\n', '\n').includes(await goal.inputValue()))
  assert.doesNotMatch(body, /api\.example\.test|getHealth|example\.json/)
  await quote.getByRole('radio', { name: /Forward Deployed Engineer/ }).check()
  const embedded = new URL(await draft.getAttribute('href')).searchParams.get('body')
  assert.match(embedded, /Forward Deployed Engineer/)
  assert.doesNotMatch(embedded, /Turnkey integration/)
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin })
  await copyRequest.click()
  await quote.getByText(/Request copied/).waitFor()
  assert.equal((await page.evaluate(() => navigator.clipboard.readText())).replaceAll('\r\n', '\n'), embedded.replaceAll('\r\n', '\n'))
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', { configurable: true, value: undefined }))
  await copyRequest.click()
  const manual = quote.getByRole('textbox', { name: 'Request to copy' })
  assert.equal(await manual.inputValue(), embedded.replaceAll('\r\n', '\n'))
  await page.evaluate(() => delete navigator.clipboard)
  await company.fill('Another company')
  assert.equal(await manual.count(), 0)
  await page.keyboard.press('Escape')
  await quote.waitFor({ state: 'hidden' })
  assert.ok(await consulting.evaluate(button => document.activeElement === button))
  await consulting.click()
  assert.equal(await company.inputValue(), '')
  assert.equal(await goal.inputValue(), '')
  await quote.getByRole('button', { name: 'Close', exact: true }).click()
  assert.equal(await source.inputValue(), originalSource)
  assert.equal(await generated.textContent(), originalCode)
  for (const layout of ['Stacked', 'Side by side']) {
    await page.getByRole('radio', { name: layout, exact: true }).check()
    assert.equal((await page.locator('.layout-choice label').allTextContents()).join('').trim(), '')
    const inputBox = await source.boundingBox()
    const outputBox = await generated.boundingBox()
    if (layout === 'Stacked') {
      assert.ok(inputBox.y + inputBox.height <= outputBox.y && inputBox.x === outputBox.x)
    } else {
      assert.ok(inputBox.x + inputBox.width <= outputBox.x && inputBox.y === outputBox.y)
    }
    for (const editor of await page.locator('.editor').all()) {
      assert.ok((await editor.boundingBox()).height > 480)
    }
    assert.equal(await source.inputValue(), originalSource)
    assert.equal(await generated.textContent(), originalCode)
  }
  assert.equal(await page.getByText('Paste your OpenAPI, pick a protocol and get code you can run.', { exact: true }).count(), 0)
  await page.locator('footer').filter({ hasText: 'Copyright © 2026 Api2Agent. All rights reserved.' }).waitFor()
  for (const tile of ['OpenAPI', 'Swagger', 'A2A', 'MCP']) {
    assert.equal(await page.locator('.bridge-port').getByText(tile, { exact: true }).isVisible(), true)
  }
  await page.waitForFunction(() => document.querySelector('.bridge-port img')?.naturalWidth === 32)
  await page.waitForFunction(() => document.querySelector('.agent-scene img')?.naturalWidth > 0)
  assert.doesNotMatch(await page.locator('.mapping-status').innerText(), /api\.example\.test/)
  const validate = page.getByRole('button', { name: 'Validate', exact: true })
  const prettify = page.getByRole('button', { name: 'Prettify', exact: true })
  const compress = page.getByRole('button', { name: 'Compress', exact: true })
  const numbers = page.locator('.line-numbers')
  assert.ok(await prettify.isDisabled())
  await validate.click()
  await page.getByText('Valid JSON', { exact: true }).waitFor()
  await prettify.click()
  const prettySource = JSON.stringify(JSON.parse(originalSource), null, 2)
  assert.equal(await source.inputValue(), prettySource)
  assert.equal((await numbers.innerText()).split('\n').length, prettySource.split('\n').length)
  assert.equal(await page.locator('.source-colors').textContent(), prettySource)
  await compress.click()
  assert.equal(await source.inputValue(), JSON.stringify(JSON.parse(originalSource)))
  assert.equal(await numbers.count(), 0)
  assert.equal(await generated.textContent(), originalCode)
  const operation = page.getByRole('combobox', { name: 'Example operation' })
  assert.match(await generated.innerText(), /AgentCard/)
  assert.match(await generated.innerText(), /getHealth/)
  assert.equal(new URL(page.url()).hash, '')
  await page.route('**/studio/api/quick-convert', route =>
    route.fulfill({ status: 503, json: { message: 'Fixture conversion interruption.' } }), { times: 1 })
  await operation.selectOption('getVersion')
  await page.getByText('Conversion unavailable', { exact: true }).waitFor()
  await operation.selectOption('getHealth')
  await generated.filter({ hasText: '/health' }).waitFor()
  await operation.selectOption('getVersion')
  await generated.filter({ hasText: '/version' }).waitFor()
  assert.doesNotMatch(await generated.innerText(), /getHealth/)
  await operation.selectOption('getHealth')
  const moreLanguages = page.getByRole('combobox', { name: 'More languages' })
  for (const protocol of ['A2A', 'MCP']) {
    await page.getByRole('radio', { name: protocol, exact: true }).check()
    const targets = ['Java', 'Python', 'Node.js', 'go', 'dotnet', 'rust']
    await moreLanguages.waitFor()
    for (const language of targets) {
      if (['go', 'dotnet', 'rust'].includes(language)) await moreLanguages.selectOption(language)
      else await page.getByRole('radio', { name: language, exact: true }).check()
      await generated.filter({ hasText: '/health' }).waitFor()
      const text = await generated.textContent()
      assert.ok(await generated.locator('.token-keyword').count() > 0)
      assert.ok(await generated.locator('.token-string').count() > 0)
      assert.match(text, /getHealth/)
      assert.doesNotMatch(text, /api2agent\.jar|ProcessBuilder|subprocess|child_process/)
      await page.getByRole('button', { name: 'Copy code', exact: true }).click()
      assert.equal((await page.evaluate(() => navigator.clipboard.readText())).replace(/\r\n/g, '\n'), text)
      const pending = page.waitForEvent('download')
      await page.getByRole('button', { name: 'Download project', exact: true }).click()
      const file = await pending
      const name = language === 'Node.js' ? 'node' : language.toLowerCase()
      assert.equal(file.suggestedFilename(), protocol.toLowerCase() + '-' + name + '-agent.zip')
      await file.saveAs(join(directory, file.suggestedFilename()))
    }
  }
  await source.fill('{')
  assert.ok(await prettify.isDisabled())
  await validate.click()
  await page.getByText('Invalid JSON', { exact: true }).waitFor()
  await page.getByRole('alert').getByText(/valid OpenAPI/).waitFor()
  assert.equal(await page.getByRole('button', { name: 'Download project', exact: true }).isDisabled(), true)
  const precise = '{"id":9007199254740993,"value":1.2300e-7,"text":"a  b","items":[{},[]]}'
  await source.fill(precise)
  await validate.click()
  await prettify.click()
  await compress.click()
  assert.equal(await source.inputValue(), precise)
  await page.getByRole('button', { name: 'Clear', exact: true }).click()
  assert.equal(await source.inputValue(), '')
  assert.ok(await prettify.isDisabled())
  assert.equal(await page.getByText('Valid JSON', { exact: true }).count(), 0)
  await page.getByLabel('OpenAPI file', { exact: true }).setInputFiles({
    name: 'warehouse.yaml',
    mimeType: 'application/yaml',
    buffer: Buffer.from(`openapi: 3.1.0
info: {title: Warehouse, version: '1'}
servers: [{url: 'http://warehouse.example.test/v1'}]
paths:
  /count:
    get:
      operationId: countStock
      responses: {'204': {description: Ready}}
  /update:
    post:
      operationId: updateStock
      responses: {'204': {description: Changed}}
`),
  })
  await generated.filter({ hasText: '/v1/count' }).waitFor()
  await page.getByText('2 discovered · 1 available · 1 excluded', { exact: true }).waitFor()
  await page.getByText('1 operation needs review', { exact: true }).click()
  await page.getByText('POST /update', { exact: true }).waitFor()
  await page.getByText('Remote sensitive operations require HTTPS.', { exact: true }).waitFor()
  const orderSpec = {
    openapi: '3.0.0',
    info: { title: 'Orders', version: '1' },
    servers: [{ url: 'http://orders.example.test/v2' }],
    paths: { '/orders/{id}': { get: {
      operationId: 'getOrder',
      parameters: [{ name: 'id', in: 'path', required: true, schema: { type: 'integer', minimum: 1, maximum: 10 } }],
      responses: { '200': { description: 'Ready', content: {
        'application/xml': { schema: { type: 'object' } },
        'application/json': { schema: { type: 'object', properties: { status: { type: 'string' } } } },
      } } },
    } } },
  }
  await source.fill(JSON.stringify(orderSpec))
  await generated.filter({ hasText: '/v2/orders/{id}' }).waitFor()
  assert.equal(await page.getByRole('button', { name: 'Download project', exact: true }).isEnabled(), true)
  await page.getByText('Run this project', { exact: true }).click()
  await page.getByText('AGENT_ALLOW_REMOTE_HTTP=true', { exact: true }).waitFor()
  orderSpec.servers[0].url = '/v2'
  orderSpec.paths['/orders/{id}'].get.responses.default = { description: 'Unexpected error' }
  await source.fill(JSON.stringify(orderSpec))
  const apiOrigin = page.getByRole('textbox', { name: 'API origin' })
  await generated.filter({ hasText: '/v2/orders/{id}' }).waitFor()
  assert.equal(await apiOrigin.count(), 0)
  await page.getByText('Origin set at runtime', { exact: true }).waitFor()
  const deferredDownload = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Download project', exact: true }).click()
  await (await deferredDownload).saveAs(join(directory, 'orders-origin-at-runtime.zip'))
  delete orderSpec.paths['/orders/{id}'].get.responses['200'].content['application/json']
  await source.fill(JSON.stringify(orderSpec))
  await page.getByText('OpenAPI imported. No available operations.', { exact: true }).waitFor()
  await page.getByText('Response content must offer application/json.', { exact: true }).waitFor()
  assert.equal(await page.getByRole('button', { name: 'Download project', exact: true }).isDisabled(), true)
  await page.reload()
  await page.getByRole('heading', { name: 'Turn an API into an agent', exact: true }).waitFor()
  await page.getByRole('button', { name: 'Studio Pro', exact: true }).click()
  await screen('01-import', 'Import your OpenAPI', false)
  assert.equal(new URL(page.url()).hash, '')
  const cookies = await context.cookies()
  const sessionCookie = cookies.find(cookie => cookie.name === 'API2AGENT_STUDIO')
  assert.ok(sessionCookie?.httpOnly && sessionCookie.sameSite === 'Strict')
  const progress = page.getByRole('navigation', { name: 'Setup steps' })
  assert.equal(await progress.count(), 0)
  await page.keyboard.press('Tab')
  assert.equal(await page.locator(':focus').innerText(), 'Skip to main content')

  await page.getByLabel('OpenAPI URL', { exact: true }).fill('https://127.0.0.1/openapi.json')
  await page.getByRole('button', { name: 'Import API', exact: true }).click()
  await page.getByRole('alert').filter({ hasText: 'Enter a public HTTP or HTTPS OpenAPI URL' }).waitFor()
  await page.locator('input[type="file"]').setInputFiles({ name: 'legacy.json', mimeType: 'application/json',
    buffer: Buffer.from('{"swagger":"2.0","info":{"title":"Inventory","version":"1"},"paths":{}}') })
  await page.getByRole('button', { name: 'Import API', exact: true }).click()
  await page.getByRole('alert').filter({ hasText: 'Use OpenAPI 3.0 or 3.1.' }).waitFor()
  await page.locator('input[type="file"]').setInputFiles({ name: 'invalid.json', mimeType: 'application/json', buffer: Buffer.from('{') })
  await page.getByRole('button', { name: 'Import API', exact: true }).click()
  await page.getByRole('alert').waitFor()
  await screen('01-invalid-source', 'Import your OpenAPI', false)
  await page.locator('input[type="file"]').setInputFiles({ name: 'example-setup.yaml', mimeType: 'application/yaml',
    buffer: Buffer.from(`
openapi: 3.1.0
info: {title: Setup example, version: '1'}
servers: [{url: 'https://setup.example.test'}]
paths:
  /login:
    get:
      operationId: login
      responses: {'204': {description: No content}}
`) })
  await page.getByRole('button', { name: 'Import API', exact: true }).click()
  await page.getByRole('heading', { name: 'Setup example', exact: true }).waitFor()
  await page.getByRole('heading', { name: 'Select operations to export' }).waitFor()
  assert.equal(await progress.count(), 0)
  assert.ok(await page.getByRole('checkbox', { name: 'Select all operations' }).isChecked())
  assert.match(await page.getByLabel('Import coverage').innerText(), /Needs setup\s+1/)
  assert.equal(await page.getByLabel('Import coverage').getByText('Unsupported', { exact: true }).count(), 0)
  await page.getByText('Studio verification compatibility', { exact: true }).click()
  assert.match(await page.getByLabel('Studio runtime coverage').innerText(), /Configure after export\s+1/)
  assert.equal(await page.getByLabel('Studio runtime coverage').getByText('Unsupported', { exact: true }).count(), 0)
  await page.getByRole('button', { name: 'Replace source' }).click()
  page.once('dialog', dialog => dialog.accept())
  await page.getByRole('button', { name: 'Try demo', exact: true }).click()
  await page.getByText('Ecommerce Agent', { exact: true }).first().waitFor()
  await page.getByRole('button', { name: 'Open test setup', exact: true }).click()
  await screen('02-connection', 'Connect to your API')
  assert.deepEqual(await progress.getByRole('button').allTextContents(), ['Import', 'Connection', 'Agent', 'Security', 'Test'])
  assert.equal(await progress.getByRole('button', { name: 'Test' }).isDisabled(), true)
  assert.equal(await page.getByRole('radio', { name: /Mock/ }).isChecked(), true)
  assert.equal(await page.getByLabel('API base URL', { exact: true }).count(), 0)
  await page.getByRole('button', { name: 'Continue', exact: true }).click()
  await screen('03-agent', 'Configure your agent')
  assert.equal(await page.getByLabel('Agent name', { exact: true }).inputValue(), 'Ecommerce Agent')
  assert.equal(await page.getByRole('checkbox', { name: /A2A/ }).isChecked(), true)
  assert.equal(await page.getByRole('checkbox', { name: /MCP/ }).isChecked(), true)
  await page.getByRole('checkbox', { name: /A2A/ }).uncheck()
  await page.getByRole('checkbox', { name: /MCP/ }).uncheck()
  assert.equal(await page.getByRole('button', { name: 'Continue', exact: true }).isDisabled(), true)
  await page.getByRole('checkbox', { name: /A2A/ }).check()
  await page.getByRole('checkbox', { name: /MCP/ }).check()
  await page.getByText('Other modes', { exact: true }).click()
  assert.equal(await page.getByText('Not available in this version', { exact: true }).count(), 2)
  await page.getByText('Other modes', { exact: true }).click()
  await page.getByRole('button', { name: 'Continue', exact: true }).click()
  await screen('04-security', 'Choose what to expose')
  const operationRows = page.getByRole('list', { name: 'Imported operations' })
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 950 })
    const selectReads = await page.getByRole('button', { name: 'Select read candidates' }).boundingBox()
    const firstOperation = await operationRows.getByRole('checkbox').first().boundingBox()
    assert.ok(Math.abs(selectReads.x - firstOperation.x) <= 1 && selectReads.y + selectReads.height < firstOperation.y)
  }
  await page.setViewportSize({ width: 1440, height: 950 })
  for (const [method, color] of [['GET', 'rgb(97, 175, 254)'], ['POST', 'rgb(73, 204, 144)'], ['DELETE', 'rgb(249, 62, 62)']]) {
    const badge = operationRows.getByText(method, { exact: true }).first()
    assert.equal(await badge.evaluate(element => getComputedStyle(element).backgroundColor), color)
  }
  assert.equal(await page.getByRole('checkbox', { name: /createOrder/ }).isDisabled(), true)
  assert.equal(await page.getByRole('checkbox', { name: /cancelOrder/ }).isDisabled(), true)
  await page.getByRole('checkbox', { name: /getProduct|GET.*\/products\/\{id\}/i }).first().check()
  const demoReview = page.getByRole('region', { name: 'getProduct', exact: true })
  assert.equal(await demoReview.getByLabel('Approved resource path').inputValue(), '/products/123')
  const demoFields = demoReview.locator('.response-field-grid').getByRole('checkbox')
  assert.equal(await demoFields.count(), 4)
  for (const field of await demoFields.all()) assert.equal(await field.isChecked(), true)
  const productName = demoReview.getByRole('checkbox', { name: 'name', exact: true })
  await productName.uncheck()
  assert.equal(await productName.isVisible(), true, 'The response field grid must stay open after deselection')
  await productName.check()
  assert.equal(await productName.isVisible(), true, 'The response field grid must stay open after re-selection')
  await productName.uncheck()
  await page.getByRole('checkbox', { name: /Only reviewed read operations are allowed/i }).check()
  if (await page.getByRole('checkbox', { name: 'Keep unavailable operations out of Studio verification' }).count()) {
    await page.getByRole('checkbox', { name: 'Keep unavailable operations out of Studio verification' }).check()
  }
  await page.getByRole('button', { name: 'Continue', exact: true }).click()
  await screen('05-test', 'Test your agent')
  const runTest = page.getByRole('button', { name: 'Run test', exact: true })
  const verificationRequests = []
  const verifyRoute = '**/studio/api/verify'
  await page.route(verifyRoute, route => {
    verificationRequests.push(route.request().postDataJSON())
    return verificationRequests.length === 1 ? route.abort('connectionreset') : route.fallback()
  })
  await runTest.click()
  await page.getByText('Test passed', { exact: true }).waitFor()
  assert.deepEqual(verificationRequests.map(request => request.protocol), ['A2A', 'A2A', 'MCP'])
  assert.equal(verificationRequests[0].attemptId, verificationRequests[1].attemptId)
  assert.notEqual(verificationRequests[1].attemptId, verificationRequests[2].attemptId)
  assert.equal(await page.getByRole('alert').count(), 0)
  await page.unroute(verifyRoute)
  const inspectRoute = '**/studio/api/inspect'
  let inspections = 0
  await page.route(inspectRoute, route => ++inspections === 1 ? route.abort('connectionreset') : route.fallback())
  const completedAttempts = []
  await page.route(verifyRoute, async route => {
    completedAttempts.push(route.request().postDataJSON().protocol)
    if (completedAttempts.length !== 1) return route.fallback()
    assert.equal((await route.fetch()).status(), 200)
    await route.abort('connectionreset')
  })
  await runTest.click()
  await page.getByText('Test passed', { exact: true }).waitFor()
  assert.equal(inspections, 2, 'Read-only discovery can be retried after an interruption')
  assert.deepEqual(completedAttempts, ['A2A', 'MCP'], 'Recover the recorded result without replaying the verification')
  assert.equal(await page.getByRole('alert').count(), 0)
  await page.unroute(inspectRoute)
  await page.unroute(verifyRoute)
  assert.deepEqual(await page.locator('.test-outcome strong').allTextContents(), ['A2A', 'MCP'])
  assert.equal(await page.locator('.test-outcome').getByText('PASS', { exact: true }).count(), 2)

  const invalidationRoute = '**/studio/api/invalidate-results'
  let invalidations = 0
  await page.route(invalidationRoute, route => ++invalidations === 1 ? route.abort('connectionreset') : route.fallback())
  await runTest.click()
  await page.getByText('Test passed', { exact: true }).waitFor()
  assert.equal(invalidations, 2, 'The same click finishes preparation after a transient interruption')
  assert.equal(await page.getByRole('alert').count(), 0)
  await page.unroute(invalidationRoute)

  await page.route(invalidationRoute, route => route.abort('connectionreset'))
  await runTest.click()
  await page.getByRole('alert').getByText(/clearing previous test results/i).waitFor()
  assert.equal(await page.getByText('Test passed', { exact: true }).count(), 0)
  await page.unroute(invalidationRoute)
  await runTest.click()
  await page.getByText('Test passed', { exact: true }).waitFor()

  await page.getByText('MCP result', { exact: true }).click()
  const result = page.getByRole('region', { name: 'Test passed' })
  const response = result.getByRole('tabpanel', { name: 'Response', exact: true }).locator('pre')
  assert.match(await response.innerText(), /"id": 123/)
  assert.doesNotMatch(await response.innerText(), /Example product/)
  await screen('05-result', 'Test your agent', false)
  assert.equal(await page.getByRole('button', { name: 'Export deployment' }).isDisabled(), true)
  await page.getByRole('button', { name: 'Open Studio' }).click()
  await page.getByRole('button', { name: 'Edit configuration' }).waitFor()
  await page.getByRole('button', { name: 'A2A Agent Card', exact: true }).click()
  await page.getByRole('button', { name: 'Inspect protocols' }).click()
  const card = page.getByRole('region', { name: 'Reviewed API reads', exact: true })
  await card.waitFor()
  await page.getByRole('heading', { name: 'Latest A2A response', exact: true }).waitFor()
  assert.match(await card.innerText(), /JSONRPC 1\.0/)
  await card.getByText('/a2a', { exact: false }).first().waitFor()
  await card.getByText('Agent Card JSON', { exact: true }).click()
  assert.match(await card.locator('pre').innerText(), /supportedInterfaces/)
  const catalog = page.getByRole('region', { name: 'Authenticated operation catalog', exact: true })
  await catalog.getByText('getProduct', { exact: true }).waitFor()
  assert.equal(await catalog.getByText('createOrder', { exact: true }).count(), 0)
  await catalog.getByText('Projected output schema', { exact: true }).click()
  const projected = await catalog.locator('details[open] pre').innerText()
  assert.match(projected, /"id"/)
  assert.doesNotMatch(projected, /"name"/)
  await catalog.getByText('Operation catalog JSON', { exact: true }).click()
  assert.match(await catalog.locator('pre').last().innerText(), /"operations"/)
  await screen('06-agent-card', 'A2A Agent Card', false)
  await page.getByRole('button', { name: 'MCP Tools', exact: true }).click()
  assert.match(await page.locator('pre').first().innerText(), /getProduct/)

  async function importUrl(url) {
    await page.getByRole('button', { name: 'Replace source' }).click()
    await page.getByLabel('OpenAPI URL', { exact: true }).fill(url)
    page.once('dialog', dialog => dialog.accept())
    await page.getByRole('button', { name: 'Import API', exact: true }).click()
    await page.getByRole('button', { name: 'Open test setup', exact: true }).click()
  }

  async function liveConnection(label) {
    await page.getByRole('radio', { name: /Live/ }).check()
    await page.getByLabel(label, { exact: true }).fill(sandbox.credential)
    await page.getByRole('button', { name: 'Set credential' }).click()
    await page.getByText(`${label} configured`, { exact: true }).waitFor()
    assert.equal(await page.getByLabel(label, { exact: true }).count(), 0)
    await page.getByRole('checkbox', { name: 'I approve this destination' }).check()
    await page.getByRole('button', { name: 'Check connection' }).click()
  }

  if (sandbox) {
    await page.getByRole('button', { name: 'Edit configuration' }).click()
    await progress.getByRole('button', { name: 'Import', exact: true }).click()
    await importUrl(sandbox.source)
    await liveConnection('API key')
    await page.getByText('Connection configured. Access will be checked in Test.', { exact: true }).waitFor()
    await screen('02-live-api-key', 'Connect to your API', false)
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    await page.getByRole('checkbox', { name: /getProduct/i }).check()
    assert.equal(await page.getByLabel('Approved resource path').inputValue(), '/products/p-1')
    assert.equal(await page.getByRole('switch', { name: 'This operation does not require credentials', exact: true }).count(), 0)
    assert.equal(await page.getByRole('checkbox', { name: 'id', exact: true }).isChecked(), true)
    assert.equal(await page.getByRole('checkbox', { name: 'echo', exact: true }).isChecked(), true)
    await page.getByRole('checkbox', { name: 'echo', exact: true }).uncheck()
    await page.getByRole('checkbox', { name: /Only reviewed read/ }).check()
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    assert.equal(await page.getByRole('button', { name: 'Run test', exact: true }).isDisabled(), true)
    await page.getByRole('checkbox', { name: /Run GET.*p-1/ }).check()
    const liveAttempts = []
    await page.route(verifyRoute, async route => {
      liveAttempts.push(route.request().postDataJSON().protocol)
      if (liveAttempts.length !== 1) return route.fallback()
      const completed = await route.fetch()
      assert.equal(completed.status(), 200)
      const repeated = await route.fetch()
      assert.equal(repeated.status(), 200)
      assert.deepEqual(await repeated.json(), await completed.json(), 'A repeated Live attempt returns the original evidence')
      await route.abort('connectionreset')
    })
    await page.getByRole('button', { name: 'Run test', exact: true }).click()
    await page.getByText('Test passed', { exact: true }).waitFor()
    assert.deepEqual(liveAttempts, ['A2A', 'MCP'], 'Recover the recorded Live result without replaying the verification')
    await page.unroute(verifyRoute)
    assert.equal(await page.locator('.test-outcome').getByText('PASS', { exact: true }).count(), 2)
    await page.getByText('Verification details', { exact: true }).click()
    assert.equal(await page.getByRole('cell', { name: 'Live', exact: true }).count(), 2)
    assert.equal(await page.getByRole('cell', { name: 'Mock', exact: true }).count(), 0)
    await page.getByText('MCP result', { exact: true }).click()
    await page.getByRole('tab', { name: 'HTTP Trace', exact: true }).click()
    await page.getByRole('tabpanel', { name: 'HTTP Trace', exact: true }).getByText('Correlation ID', { exact: true }).waitFor()
    await screen('05-live-result', 'Test your agent', false)

    const download = page.waitForEvent('download')
    await page.getByRole('button', { name: 'Download review' }).click()
    const review = await readFile(await (await download).path(), 'utf8')
    assert.match(JSON.parse(review).digest, /^[a-f0-9]{64}$/)
    assert.ok(!review.includes(sandbox.credential) && !review.includes('memory:') && !review.includes('csrf'))

    const exportDeployment = page.getByRole('button', { name: 'Export deployment', exact: true })
    assert.equal(await exportDeployment.isDisabled(), true)
    await page.getByText('Complete Deployment settings.', { exact: true }).waitFor()
    await page.getByRole('heading', { name: 'Your agent', exact: true }).waitFor()
    await page.getByText('Deployment settings', { exact: true }).click()
    await page.getByText('Runtime and identity', { exact: true }).click()
    const pinnedImage = page.getByLabel('Pinned runtime image', { exact: true })
    assert.equal(await pinnedImage.inputValue(), 'example.test/api2agent@sha256:' + 'a'.repeat(64))
    assert.equal(await page.getByLabel('Upstream service identity', { exact: true }).inputValue(), 'api2agent-upstream')
    for (const [label, value] of Object.entries({
      'Public HTTPS origin': 'https://agent.example.test',
      'Trusted issuer': 'https://login.example.test',
      'Authorized caller subjects': 'reviewer',
      'Pinned runtime image': 'example.test/api2agent:invalid-fixture-image',
      'RSA public key': 'Fixture public key',
      'getProduct productKey file reference': 'file:product_key',
    })) {
      await page.getByLabel(label, { exact: true }).fill(value)
    }
    await page.getByText('After deployment', { exact: true }).click()
    await page.getByText('https://agent.example.test/.well-known/agent-card.json', { exact: true }).waitFor()
    const client = page.waitForEvent('download')
    await page.getByRole('button', { name: 'Download script', exact: true }).click()
    const clientScript = await readFile(await (await client).path(), 'utf8')
    assert.match(clientScript, /https:\/\/agent\.example\.test\/a2a/)
    assert.ok(clientScript.includes('getProduct') && clientScript.includes('p-1') && !clientScript.includes(sandbox.credential))
    await screen('05-delivery', 'Test your agent', false)
    await page.getByText('Test passed', { exact: true }).waitFor()
    assert.equal(await exportDeployment.isEnabled(), true)
    await exportDeployment.click()
    const deploymentError = page.getByRole('alert').filter({ hasText: /Pinned runtime image.*SHA-256/ })
    await deploymentError.waitFor()
    assert.doesNotMatch(await deploymentError.innerText(), /invalid-fixture-image/)
    await pinnedImage.fill('example.test/api2agent@sha256:' + 'a'.repeat(64))
    await page.getByText('Test passed', { exact: true }).waitFor()
    const exported = page.waitForEvent('download')
    await exportDeployment.click()
    assert.equal((await exported).suggestedFilename(), 'api2agent-deployment.zip')

    await page.getByRole('button', { name: 'Back', exact: true }).click()
    await page.getByLabel('Approved resource path').fill('/products/p-2')
    await page.getByRole('checkbox', { name: /Only reviewed read/ }).check()
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    assert.equal(await page.getByText('Test passed', { exact: true }).count(), 0)
    await page.getByRole('checkbox', { name: /Run GET.*p-2/ }).check()
    await page.getByRole('button', { name: 'Run test', exact: true }).click()
    await page.getByText('Test failed', { exact: true }).waitFor()
    await page.getByText(/could not find this resource/).first().waitFor()
    await screen('05-live-failure', 'Test your agent', false)

    await progress.getByRole('button', { name: 'Import', exact: true }).click()
    await importUrl(sandbox.oauthSource)
    await liveConnection('Client Secret')
    await page.getByText('Token obtained. API permissions will be checked in Test.', { exact: true }).waitFor()
    await screen('02-live-oauth', 'Connect to your API', false)
    await page.getByRole('button', { name: 'Back', exact: true }).click()
    await page.getByRole('button', { name: 'Replace source' }).click()
    await page.locator('input[type="file"]').setInputFiles({ name: 'public-reads.yaml', mimeType: 'application/yaml', buffer: Buffer.from(`
openapi: 3.1.0
info: {title: Public reads, version: '1'}
servers: [{url: "${new URL(sandbox.source).origin}"}]
paths:
  /baseline:
    get:
      operationId: getBaseline
      security: []
      responses: {'204': {description: No content}}
  /health:
    get:
      operationId: getHealth
      responses: {'204': {description: No content}}
  /status:
    get:
      operationId: getStatus
      security: [{}]
      responses: {'204': {description: No content}}
`) })
    page.once('dialog', dialog => dialog.accept())
    await page.getByRole('button', { name: 'Import API', exact: true }).click()
    const advance = page.getByRole('button', { name: 'Continue', exact: true })
    await page.getByRole('button', { name: 'Open test setup', exact: true }).click()
    await page.getByRole('radio', { name: /Live/ }).check()
    await page.getByRole('checkbox', { name: 'This API does not require credentials', exact: true }).check()
    await page.getByRole('checkbox', { name: 'I approve this destination' }).check()
    await advance.click()
    await advance.click()
    await page.getByRole('button', { name: 'Select read candidates' }).click()
    assert.equal(await page.getByRole('region', { name: 'getBaseline', exact: true }).getByLabel('Approved resource path').inputValue(), '/baseline')
    const confirmSafeReads = page.getByRole('checkbox', { name: /Only reviewed read/ })
    assert.equal(await advance.isDisabled(), true)
    const confirmationFor = operation => page.getByRole('region', { name: operation, exact: true })
      .getByRole('switch', { name: 'This operation does not require credentials', exact: true })
    await confirmationFor('getStatus').press('Space')
    assert.equal(await confirmationFor('getStatus').isChecked(), false)
    await confirmSafeReads.check()
    assert.match((await page.getByRole('status').allTextContents()).join(' '), /Confirm .*getStatus/)
    assert.equal(await advance.isDisabled(), true)
    await page.getByRole('region', { name: 'getStatus', exact: true })
      .getByText('This operation does not require credentials', { exact: true }).click()
    await confirmSafeReads.check()
    for (const operation of ['getBaseline', 'getHealth', 'getStatus']) assert.equal(await confirmationFor(operation).isChecked(), true)
    assert.equal(await advance.isDisabled(), false)
    await screen('04-live-public-reads', 'Choose what to expose', false)
    await advance.click()
    await page.getByRole('heading', { name: 'Test your agent', exact: true }).waitFor()
    const localStartRoute = '**/studio/api/local-start'
    const stateRoute = '**/studio/api/state'
    let startRequests = 0
    let stateReads = 0
    await page.route(localStartRoute, async route => {
      startRequests++
      const started = await route.fetch()
      assert.equal(started.status(), 200)
      assert.match((await started.json()).localAgent.a2a, /^https:\/\/127\.0\.0\.1:/)
      await route.abort('connectionreset')
    })
    await page.route(stateRoute, route => ++stateReads === 1
      ? route.fulfill({ status: 409, json: { code: 'SESSION_BUSY' } }) : route.fallback())
    await page.getByRole('button', { name: 'Start local agent', exact: true }).click()
    const stopAgent = page.getByRole('button', { name: 'Stop local agent', exact: true })
    await stopAgent.waitFor()
    assert.equal(startRequests, 1)
    assert.equal(stateReads, 2)
    assert.equal(await page.getByRole('alert').count(), 0)
    await page.unroute(localStartRoute)
    await page.unroute(stateRoute)
    await stopAgent.click()
    await stopAgent.waitFor({ state: 'hidden' })
    await progress.getByRole('button', { name: 'Connection', exact: true }).click()
    await page.getByRole('button', { name: 'Back', exact: true }).click()
    await page.getByRole('button', { name: 'Replace source' }).click()
    await page.locator('input[type="file"]').setInputFiles({ name: 'warehouse.yaml', mimeType: 'application/yaml', buffer: Buffer.from(`
openapi: 3.1.0
info: {title: Warehouse, version: '3'}
paths:
  /stock:
    get:
      operationId: countStock
      responses: {'204': {description: No content}}
  /documents:
    get:
      operationId: getBinary
      responses:
        '200':
          description: PDF download
          content:
            application/pdf:
              schema: {type: string}
`) })
    page.once('dialog', dialog => dialog.accept())
    await page.getByRole('button', { name: 'Import API', exact: true }).click()
    await page.getByRole('heading', { name: 'Warehouse' }).waitFor()
    await page.getByText('Studio verification compatibility', { exact: true }).click()
    await page.getByText('1 unsupported operation', { exact: true }).click()
    await page.locator('details[open]').getByText('/documents', { exact: true }).waitFor()
    await page.getByRole('button', { name: 'Open test setup', exact: true }).click()
    for (let index = 0; index < 2; index++) await page.getByRole('button', { name: 'Continue', exact: true }).click()
    await page.getByRole('heading', { name: 'Choose what to expose' }).waitFor()
    assert.equal(await page.getByRole('checkbox', { name: /getBinary/i }).isDisabled(), true)
    assert.equal(await page.getByRole('checkbox', { name: /countStock/i }).isEnabled(), true)
    assert.equal(await page.getByText('getProduct', { exact: true }).count(), 0)
    await page.reload()
    await page.getByRole('heading', { name: 'Warehouse' }).waitFor()
    assert.equal(await progress.count(), 0)
    await page.getByRole('button', { name: 'Open test setup', exact: true }).click()
    for (let index = 0; index < 2; index++) await advance.click()
    await page.getByRole('checkbox', { name: /countStock/i }).check()
    await page.getByRole('checkbox', { name: 'Keep unavailable operations out of Studio verification', exact: true }).check()
    await confirmSafeReads.check()
    await advance.click()
    const exportTemplate = page.getByRole('button', { name: 'Export deployment template', exact: true })
    assert.equal(await exportTemplate.isDisabled(), true)
    await page.getByLabel('Protocol', { exact: true }).selectOption('MCP')
    await page.getByRole('button', { name: 'Run test', exact: true }).click()
    await page.getByText('Test passed', { exact: true }).waitFor()
    await page.getByText('Verification details', { exact: true }).click()
    assert.equal(await page.getByRole('cell', { name: 'Mock', exact: true }).count(), 2)
    assert.equal(await page.getByRole('cell', { name: 'Live', exact: true }).count(), 0)
    assert.equal(await exportTemplate.isDisabled(), true)
    await page.getByLabel('Protocol', { exact: true }).selectOption('A2A')
    await page.getByRole('button', { name: 'Run test', exact: true }).click()
    await page.getByText('Test passed', { exact: true }).waitFor()
    assert.equal(await exportTemplate.isEnabled(), true)
    const template = page.waitForEvent('download')
    await exportTemplate.click()
    assert.equal((await template).suggestedFilename(), 'api2agent-deployment-template.zip')
  }
  assert.deepEqual(await page.evaluate(() => [localStorage.length, sessionStorage.length]), [0, 0])
  assert.deepEqual(pageErrors, [])
  assert.deepEqual(outbound, [])

  const workspaceBeforeReturning = await (await page.request.get(origin + '/studio/api/state')).json()
  await page.getByRole('link', { name: 'Back to converter' }).click()
  await page.getByRole('heading', { name: 'Turn an API into an agent', exact: true }).waitFor()
  await page.getByRole('button', { name: 'Studio Pro', exact: true }).click()
  await page.getByRole('heading', { name: 'Import your OpenAPI', exact: true }).waitFor()
  const workspaceAfterReturning = await (await page.request.get(origin + '/studio/api/state')).json()
  assert.equal(workspaceAfterReturning.csrf, workspaceBeforeReturning.csrf)
  assert.deepEqual(workspaceAfterReturning.source, workspaceBeforeReturning.source)

  const replaceCheckoutSource = page.getByRole('button', { name: 'Replace source', exact: true })
  if (await replaceCheckoutSource.isVisible()) await replaceCheckoutSource.click()
  await page.locator('input[type="file"]').setInputFiles({
    name: 'checkout.yaml', mimeType: 'application/yaml', buffer: Buffer.from(`
openapi: 3.1.0
info: {title: Checkout example, version: '1'}
servers: [{url: 'https://checkout-example.test'}]
paths:
  /status:
    get:
      operationId: getStatus
      responses:
        '204': {description: Available}
`),
  })
  page.once('dialog', dialog => dialog.accept())
  await page.getByRole('button', { name: 'Import API', exact: true }).click()
  await page.getByRole('heading', { name: 'Checkout example', exact: true }).waitFor()

  const checkoutId = 'cs_test_browserPaidExport'
  const checkoutUrl = 'https://checkout.stripe.com/c/pay/' + checkoutId
  const returnUrl = origin + '/studio/payment?session_id=' + checkoutId
  const requests = []
  let paidOrder
  await page.route('**/studio/api/state', async route => {
    const response = await route.fetch()
    await route.fulfill({ response, json: { ...await response.json(), projectCheckoutEnabled: true } })
  }, { times: 1 })
  await page.route('**/studio/api/project-checkout', async route => {
    paidOrder = route.request().postDataJSON()
    await route.fulfill({ json: { sessionId: checkoutId, url: checkoutUrl } })
  }, { times: 1 })
  await page.route('**/studio/api/examples.zip', async route => {
    requests.push(route.request().postDataJSON())
    if (requests.length === 1) {
      await route.fulfill({ status: 402, json: { code: 'PAYMENT_REQUIRED', message: 'Payment is processing.' } })
    } else {
      await route.fulfill({
        contentType: 'application/zip', headers: { 'X-Project-Downloads-Remaining': String(4 - requests.length) },
        body: Buffer.from('504b0506' + '00'.repeat(18), 'hex'),
      })
    }
  })
  await context.route(checkoutUrl, route => route.fulfill({ contentType: 'text/html', body:
    `<a href="${returnUrl}#payment-cancelled">Cancel checkout</a>` }))
  await page.reload()
  const checkoutButton = page.getByRole('button', { name: /Download project with .* operations — £5 checkout/ })
  await checkoutButton.waitFor()
  const openingCheckout = page.waitForEvent('popup')
  await checkoutButton.click()
  const checkoutTab = await openingCheckout
  await checkoutTab.getByRole('link', { name: 'Cancel checkout' }).click()
  await checkoutTab.getByText('Checkout was cancelled. You can reopen it from Studio Pro.').waitFor()
  assert.deepEqual(requests, [])

  const unrelated = await context.newPage()
  await unrelated.goto(origin + '/studio/payment?session_id=cs_test_browserUnrelated#payment-complete')
  assert.equal((await unrelated.getByRole('status').textContent()).includes('Confirming'), true)
  assert.deepEqual(requests, [])
  await unrelated.close()

  await checkoutTab.goto(checkoutUrl)
  await checkoutTab.getByRole('link', { name: 'Cancel checkout' }).waitFor()
  const downloadCount = []
  page.on('download', file => downloadCount.push(file.suggestedFilename()))
  const paidZip = page.waitForEvent('download')
  const checkoutClosed = checkoutTab.waitForEvent('close')
  const returned = checkoutTab.goto(returnUrl + '#payment-complete', { waitUntil: 'commit' })
  const [, file] = await Promise.all([returned, paidZip, checkoutClosed])
  assert.match(file.suggestedFilename(), /^api2agent-a2a-java-projects\.zip$/)
  assert.deepEqual(requests, Array(2).fill({ ...paidOrder, sessionId: checkoutId }))
  await page.getByText('Payment verified. Your download has started.').waitFor()
  const repeatedReturn = await context.newPage()
  await repeatedReturn.goto(returnUrl + '#payment-complete').catch(error => { if (!repeatedReturn.isClosed()) throw error })
  if (!repeatedReturn.isClosed()) {
    await repeatedReturn.getByText('Continue in your original Studio Pro tab.').waitFor()
      .catch(error => { if (!repeatedReturn.isClosed()) throw error })
    await repeatedReturn.close()
  }
  assert.equal(downloadCount.length, 1)
  assert.equal(requests.length, 2)
  await page.getByText('2 downloads remaining', { exact: true }).waitFor()
  const repeatDownload = page.getByRole('button', { name: 'Download project again', exact: true })
  const secondZip = page.waitForEvent('download')
  await repeatDownload.click()
  await secondZip
  await page.getByText('1 download remaining', { exact: true }).waitFor()
  const thirdZip = page.waitForEvent('download')
  await repeatDownload.click()
  await thirdZip
  const exhausted = page.getByRole('button', { name: 'Download limit reached', exact: true })
  await exhausted.waitFor()
  assert.ok(await exhausted.isDisabled())
  assert.equal(downloadCount.length, 3)
  await page.getByRole('combobox', { name: 'Export language' }).selectOption('python')
  await checkoutButton.waitFor()
  await page.getByRole('combobox', { name: 'Export language' }).selectOption('java')
  assert.ok(await exhausted.isDisabled())
  assert.equal(requests.length, 4)
  await page.getByRole('button', { name: 'Sign out' }).click()
  await page.getByRole('heading', { name: 'Open your local Studio' }).waitFor()
  assert.equal((await page.request.get(origin + '/studio/api/state')).status(), 401)
  process.stdout.write(`Studio UX wizard, dual-protocol Mock${sandbox ? ' and Live' : ''}, layout and isolated session passed.\n`)
  if (axeSource) process.stdout.write(`Accessibility checks passed on ${accessibility.length} screens.\n`)
} finally {
  await browser.close()
}
