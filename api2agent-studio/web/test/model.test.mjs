import test from 'node:test'
import assert from 'node:assert/strict'
import { buildArguments, newDraft, pathArguments, reviewChanges, reviewPayload, suggestResourcePath } from '../node_modules/.studio-test/model.js'

const schema = (type, items) => ({ dialect: 'OPENAPI_3_1', json: JSON.stringify({ type, items }) })
const operation = {
  operationId: 'getProduct', method: 'GET', pathTemplate: '/products/{id}',
  serverOptions: ['https://sandbox.example.test'], status: 'SUPPORTED', diagnostics: [],
  responses: [], security: { alternatives: [{}], schemes: {} },
  parameters: [
    { name: 'id', location: 'path', required: true, schema: schema('string') },
    { name: 'scores', location: 'query', required: true, schema: schema('array', { type: 'integer' }) },
    { name: 'trace', location: 'header', required: true, schema: schema('boolean') },
    { name: 'view', location: 'cookie', required: false, schema: schema('string') },
    { name: 'label', location: 'query', required: false, schema: schema('string') },
  ],
}

test('builds only present groups and preserves false, empty string and numeric arrays', () => {
  assert.deepEqual(buildArguments(operation, {
    'path:id': 'p-1', 'query:scores': '[1,2]', 'header:trace': 'false', 'query:label': '',
  }), {
    parameters: { path: { id: 'p-1' }, query: { scores: [1, 2], label: '' }, headers: { trace: false } },
  })
})

test('rejects absent required values and arrays with incorrect element types', () => {
  assert.throws(() => buildArguments(operation, {}), /id is required/)
  assert.throws(() => buildArguments(operation, {
    'path:id': 'p-1', 'query:scores': '[1,"2"]', 'header:trace': 'false',
  }), /scores.*integer/)
})

test('suggests demo values but leaves security and live authorization unconfirmed', () => {
  const draft = newDraft(operation, true)
  assert.equal(draft.serverUrl, 'https://sandbox.example.test')
  assert.equal(draft.securityAlternative, '0')
  assert.equal(draft.confirmedNoAuthentication, false)
  assert.equal(draft.liveAllowed, false)
  assert.deepEqual(draft.protocols, ['MCP', 'A2A'])
  assert.equal(draft.outputPointers, '/id')
  assert.equal(draft.resourcePath, '/products/p-1')
})

test('submits the exact typed non-path profile together with verification path arguments', () => {
  const draft = { ...newDraft(operation, false), confirmedNoAuthentication: true,
    argumentProfile: { 'query:scores': '[1]', 'header:trace': 'false' }, outputPointers: ' /id \r\n /name ',
  }
  const payload = reviewPayload(operation, draft)
  assert.deepEqual(payload.argumentProfile, { query: { scores: [1] }, headers: { trace: false } })
  assert.deepEqual(payload.outputPointers, ['/id', '/name'])
  assert.deepEqual(buildArguments(operation, { 'path:id': 'p-1' }, payload.argumentProfile), {
    parameters: { path: { id: 'p-1' }, query: { scores: [1] }, headers: { trace: false } },
  })
  assert.equal(reviewChanges(payload, { ...payload, credentials: ['temporary'] }), false)
  assert.throws(() => reviewPayload(operation, newDraft(operation, false)), /scores is required/)
})

test('suggests a static resource path with upstream prefix and extracts typed array path values', () => {
  assert.equal(suggestResourcePath({ ...operation, pathTemplate: '/products' }, 'https://sandbox.example.test/v1/'), '/v1/products')
  assert.equal(suggestResourcePath(operation, 'https://sandbox.example.test/v1/'), '')
  const reviewed = { ...operation, pathTemplate: '/products/{id}/{scores}', parameters: [operation.parameters[0],
    { ...operation.parameters[1], location: 'path' },
  ] }
  assert.deepEqual(pathArguments(reviewed, 'https://sandbox.example.test/v1/', '/v1/products/p%2B1/1,2'), {
    'path:id': 'p+1', 'path:scores': '[1,2]',
  })
})

test('suggests known peers and forwards the root response pointer only when explicitly entered', () => {
  const withPeers = { ...operation, provisionedPeers: { 'https://sandbox.example.test': ['192.0.2.1'] } }
  const draft = newDraft(withPeers, false)
  assert.equal(draft.peers, '192.0.2.1')
  assert.equal(draft.liveAllowed, false)
  const fields = { 'query:scores': '[1]', 'header:trace': 'false' }
  assert.deepEqual(reviewPayload(operation, { ...draft, argumentProfile: fields }).outputPointers, [])
  assert.deepEqual(reviewPayload(operation, { ...draft, argumentProfile: fields, outputPointers: '""' }).outputPointers, [''])
})
