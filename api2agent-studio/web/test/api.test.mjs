import assert from 'node:assert/strict'
import test from 'node:test'
import { downloadLocalAgent, StudioError } from '../node_modules/.studio-test/api.js'

function interruptedResponse() {
  return new Response(new ReadableStream({
    start(controller) {
      controller.error(new TypeError('Failed to fetch'))
    },
  }))
}

test('retries an interrupted local ZIP response once and saves the complete download', async t => {
  const zip = new Blob(['archive'], { type: 'application/zip' })
  let transfers = 0
  const fetch = t.mock.method(globalThis, 'fetch', async () => ++transfers === 1
    ? interruptedResponse() : new Response(zip))
  const anchor = { click: t.mock.fn() }
  const document = globalThis.document
  const window = globalThis.window
  globalThis.document = { createElement: () => anchor }
  globalThis.window = { setTimeout: callback => callback() }
  t.after(() => {
    globalThis.document = document
    globalThis.window = window
  })

  await downloadLocalAgent('csrf-token')

  assert.equal(fetch.mock.callCount(), 2)
  for (const { arguments: [endpoint, request] } of fetch.mock.calls) {
    assert.equal(endpoint, '/studio/api/local-package')
    assert.equal(request.headers.get('X-Studio-CSRF'), 'csrf-token')
  }
  assert.equal(anchor.download, 'api2agent-local.zip')
  assert.equal(anchor.click.mock.callCount(), 1)
})

test('explains persistent local ZIP interruption and leaves HTTP failures intact', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => interruptedResponse())
  await assert.rejects(() => downloadLocalAgent('csrf-token'), /Local agent download was interrupted/)
  assert.equal(fetch.mock.callCount(), 2)

  fetch.mock.mockImplementation(async () => Response.json({
    code: 'ACCESS_REQUIRED', message: 'An authorized local Studio session is required.',
  }, { status: 401 }))
  await assert.rejects(() => downloadLocalAgent('csrf-token'),
    error => error instanceof StudioError && error.status === 401 && error.code === 'ACCESS_REQUIRED')
  assert.equal(fetch.mock.callCount(), 3)
})
