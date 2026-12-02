import assert from 'node:assert/strict'
import test from 'node:test'
import { a2aClient, productionA2a } from '../node_modules/.studio-test/a2a-client.js'

test('only builds a production client from a bare HTTPS origin', () => {
  assert.deepEqual(productionA2a('https://agent.example.test'), {
    agentCard: 'https://agent.example.test/.well-known/agent-card.json',
    a2a: 'https://agent.example.test/a2a',
  })
  for (const invalid of ['http://agent.example.test', 'https://agent.example.test/path', 'https://user@agent.example.test']) {
    assert.equal(productionA2a(invalid), undefined)
  }
})

test('local and production clients carry the same reviewed A2A call and read credentials at runtime', () => {
  const args = { parameters: { path: { id: 'value' } } }
  const local = a2aClient('https://127.0.0.1:8123/a2a', 'getHealth', args, true)
  const production = a2aClient('https://agent.example.test/a2a', 'getHealth', args, false)
  assert.match(local, /agent-connection\.json|api2agent-local-connection\.json/)
  assert.match(local, /connection\.a2a !== endpoint/)
  assert.match(local, /connection\.certificate/)
  assert.match(production, /process\.env\.A2A_TOKEN/)
  for (const source of [local, production]) {
    assert.match(source, /SendMessage/)
    assert.match(source, /getHealth/)
    assert.match(source, /value/)
    assert.match(source, /A2A-Extensions/)
    assert.doesNotMatch(source, /rejectUnauthorized:\s*false/)
  }
})
