import assert from 'node:assert/strict'
import test from 'node:test'
import { downloadLocalAgent, StudioError } from '../node_modules/.studio-test/api.js'

test('prepares the local ZIP once and lets the browser download the attachment', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => new Response(null, { status: 204 }))
  const anchor = { click: t.mock.fn() }
  const document = globalThis.document
  globalThis.document = { createElement: () => anchor }
  t.after(() => {
    globalThis.document = document
  })

  await downloadLocalAgent('csrf-token')

  assert.equal(fetch.mock.callCount(), 1)
  const [endpoint, request] = fetch.mock.calls[0].arguments
  assert.equal(endpoint, '/studio/api/local-package')
  assert.equal(request.method, 'POST')
  assert.equal(request.headers.get('X-Studio-CSRF'), 'csrf-token')
  assert.equal(anchor.href, '/studio/api/local-package')
  assert.equal(anchor.download, 'api2agent-local.zip')
  assert.equal(anchor.click.mock.callCount(), 1)
})

test('reports package preparation errors without navigating', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({
    code: 'ACCESS_REQUIRED', message: 'An authorized local Studio session is required.',
  }, { status: 401 }))
  await assert.rejects(() => downloadLocalAgent('csrf-token'),
    error => error instanceof StudioError && error.status === 401 && error.code === 'ACCESS_REQUIRED')
  assert.equal(fetch.mock.callCount(), 1)
})
