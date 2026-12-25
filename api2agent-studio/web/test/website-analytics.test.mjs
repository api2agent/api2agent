import test from 'node:test'
import assert from 'node:assert/strict'
import { measurementId, eventFields, googleTagUrl } from '../website/analytics/policy.mjs'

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

test('exactly one Google loader is selected and invalid settings fail closed', () => {
  assert.equal(googleTagUrl(), '')
  assert.equal(googleTagUrl('G-123456789A'), 'https://www.googletagmanager.com/gtag/js?id=G-123456789A')
  assert.equal(googleTagUrl('G-123456789A', 'GTM-12345678'), 'https://www.googletagmanager.com/gtm.js?id=GTM-12345678')
  assert.throws(() => googleTagUrl('', 'GTM-12345678'))
  for (const value of ['G-123456789A', 'GTM-', 'GTM-12345678&l=x', 'GTM-12345678"']) {
    assert.throws(() => googleTagUrl('G-123456789A', value))
  }
})
