import test from 'node:test'
import assert from 'node:assert/strict'
import { measurementId, eventFields } from '../website/analytics/policy.mjs'

test('website analytics requires an explicit public measurement ID', () => {
  assert.equal(measurementId(undefined), '')
  assert.equal(measurementId('G-123456789A'), 'G-123456789A')
  for (const value of ['UA-123', 'G-123456789A&x=1', 'G-123456789A\n', 'G-']) {
    assert.throws(() => measurementId(value))
  }
})

test('only approved public analytics fields reach the measurement frame', () => {
  const details = { protocol: 'MCP', language: 'python', source: 'private', path: '/private', email: 'private' }
  assert.deepEqual(eventFields('project_download', details), { agent_protocol: 'MCP', code_language: 'python' })
  assert.deepEqual(eventFields('consulting_clicked', details), {})
  assert.deepEqual(eventFields('cli_install_copied', details), { agent_protocol: 'MCP' })
  for (const name of ['page_view', 'file_download', 'constructor', 'private']) assert.equal(eventFields(name, details), null)
  assert.equal(eventFields('code_copied', { ...details, language: 'secret' }), null)
  assert.equal(eventFields('conversion_completed', { ...details, protocol: 'secret' }), null)
  assert.equal(eventFields('conversion_completed', null), null)
})
