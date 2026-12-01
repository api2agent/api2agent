import test from 'node:test'
import assert from 'node:assert/strict'
import * as model from '../node_modules/.studio-test/model.js'

const { buildArguments, newDraft, pathArguments, reviewChanges, reviewPayload, sandboxPostAvailable, sandboxPostCandidate,
  sandboxPostExportReason, suggestResourcePath, verificationPayload, verificationProtocols } = model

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
  assert.deepEqual(draft.outputPointers, [])
  assert.equal(draft.resourcePath, '/products/sample')
})

test('submits the exact typed non-path profile together with verification path arguments', () => {
  const draft = { ...newDraft(operation, false), confirmedNoAuthentication: true, resourcePath: '/products/p-1',
    argumentProfile: { 'query:scores': '[1]', 'header:trace': 'false' }, outputPointers: ['/name', '/id'],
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

test('keeps synthesized paths in Mock and preserves operator edits on the same destination', () => {
  const url = operation.serverOptions[0]
  const draft = newDraft(operation, true)
  assert.equal(draft.resourcePath, '/products/sample')
  const live = model.draftResourcePath(operation, url, false, draft)
  assert.equal(live.resourcePath, '')
  assert.equal(model.draftResourcePath(operation, url, true, { ...draft, ...live }).resourcePath, '/products/sample')
  const edited = { ...draft, resourcePath: '/products/p-7', resourcePathSource: 'edited' }
  assert.equal(model.draftResourcePath(operation, url, false, edited).resourcePath, '/products/p-7')
  assert.throws(() => reviewPayload(operation, { ...draft, liveAllowed: true,
    argumentProfile: { 'query:scores': '[1]', 'header:trace': 'false' },
  }), /concrete resource path/)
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

test('prefills a concrete upstream resource from a valid OpenAPI default', () => {
  const withDefault = { ...operation, parameters: [{ ...operation.parameters[0],
    schema: { dialect: 'OPENAPI_3_1', json: '{"type":"string","default":"p 1","enum":["p 2","p 1"]}' },
  }] }
  assert.equal(suggestResourcePath(withDefault, 'https://sandbox.example.test/v1/'), '/v1/products/p%201')
  assert.equal(newDraft(withDefault, false).resourcePath, '/products/p%201')
})

test('leaves unsafe or ambiguous path suggestions blank', () => {
  for (const shape of [
    { type: 'string', default: '../other' }, { type: 'string', default: '%2Fproducts' },
    { type: 'string', default: '${REFERENCE}' }, { type: 'string', default: 'p-2', enum: ['p-1', 'p-3'] },
    { type: 'integer', default: 10, minimum: 11 },
    { type: 'array', items: { type: 'string' }, default: [] },
  ]) {
    const input = { ...operation, parameters: [{ ...operation.parameters[0],
      schema: { dialect: 'OPENAPI_3_1', json: JSON.stringify(shape) },
    }] }
    assert.equal(suggestResourcePath(input, 'https://sandbox.example.test/v1/'), '')
  }
  assert.equal(suggestResourcePath(operation, 'https:'), '')
})

test('uses fixed schema values and serializes path array separators distinctly', () => {
  const fixed = { ...operation, parameters: [{ ...operation.parameters[0],
    schema: { dialect: 'OPENAPI_3_1', json: '{"type":"array","items":{"type":"string"},"const":["p,1","p!2"]}' },
  }] }
  assert.equal(suggestResourcePath(fixed, 'https://sandbox.example.test/'), '/products/p%2C1,p%212')
  assert.deepEqual(pathArguments(fixed, 'https://sandbox.example.test/', '/products/p%2C1,p%212'), {
    'path:id': '["p,1","p!2"]',
  })
})

const response = (status, shape) => ({
  status, mediaType: 'application/json', schema: { dialect: 'OPENAPI_3_1', json: JSON.stringify(shape) },
})

test('preselects safe declared leaves while excluding opaque, write-only and credential fields', () => {
  const input = { ...operation, responses: [
    response(200, { type: 'object', properties: {
      id: { type: 'integer' },
      items: { type: 'array', items: { type: 'object', properties: {
        label: { type: 'string' }, accessToken: { type: 'string' }, password: { type: 'string' },
        secretReference: { type: 'string' }, privateValue: { type: 'string', writeOnly: true },
      } } },
      metadata: {}, details: { type: 'object' },
    } }),
    response(403, { type: 'object', properties: { reason: { type: 'string' } } }),
  ] }
  assert.deepEqual(model.responseFields(input), [
    { pointer: '/id', label: 'id' }, { pointer: '/items/label', label: 'items[].label' },
  ])
  assert.deepEqual(newDraft(input, false).outputPointers, ['/id', '/items/label'])
})

test('preserves imported property names as exact JSON pointer values', () => {
  const values = { 'label\nmore': { type: 'string' }, 'label ': { type: 'integer' }, 'a/b~c': { type: 'boolean' } }
  const input = { ...operation, parameters: [], pathTemplate: '/products', responses: [
    response(200, { type: 'object', properties: values }),
  ] }
  assert.deepEqual(reviewPayload(input, newDraft(input, false)).outputPointers, ['/a~1b~0c', '/label\nmore', '/label '])
})

test('does not select a whole value that expands a different response variant', () => {
  const input = { ...operation, responses: [
    response(200, { type: 'object', properties: { data: { type: 'string' } } }),
    response(202, { type: 'object', properties: { data: { type: 'object', properties: {
      id: { type: 'integer' }, accessToken: { type: 'string' },
    } } } }),
    response(203, { type: 'string' }),
  ] }
  assert.deepEqual(model.responseFields(input), [{ pointer: '/data/id', label: 'data.id' }])
})

test('offers an explicitly typed scalar root but never defaults a previously saved field selection', () => {
  const input = { ...operation, responses: [response(200, { type: 'boolean' })] }
  const saved = { resourcePath: '/products/p-3', outputPointers: [], argumentProfile: {}, peers: [] }
  assert.deepEqual(newDraft(input, false).outputPointers, [''])
  assert.deepEqual(newDraft(input, false, saved).outputPointers, [])
  assert.equal(newDraft(input, false, saved).resourcePath, '/products/p-3')
})

test('suggests known peers and forwards the root response pointer only when explicitly entered', () => {
  const withPeers = { ...operation, provisionedPeers: { 'https://sandbox.example.test': ['192.0.2.1'] } }
  const draft = newDraft(withPeers, false)
  assert.equal(draft.peers, '192.0.2.1')
  assert.equal(draft.liveAllowed, false)
  const fields = { 'query:scores': '[1]', 'header:trace': 'false' }
  assert.deepEqual(reviewPayload(operation, { ...draft, resourcePath: '/products/p-1', argumentProfile: fields }).outputPointers, [])
  assert.deepEqual(reviewPayload(operation, { ...draft, resourcePath: '/products/p-1', argumentProfile: fields, outputPointers: [''] }).outputPointers, [''])
})

const serverUrl = 'https://sandbox.example.test'
const sandboxPost = {
  operationId: 'submitSample', method: 'POST', pathTemplate: '/submit/{id}', serverOptions: [serverUrl],
  status: 'SUPPORTED', diagnostics: [], responses: [], parameters: [operation.parameters[0]],
  security: { alternatives: [{}, { token: [] }], schemes: { token: { type: 'bearer' } } },
  requestBody: { required: false, mediaType: 'application/json', schema: schema('object') },
  provisionedPeers: { [serverUrl]: ['192.0.2.1'] },
  sandboxPostDestinations: [serverUrl], sandboxPostResources: { [serverUrl]: ['/submit/test'] },
}
const liveSandbox = { mode: 'LIVE', environment: 'sandbox', serverUrl, destinationConfirmed: true }

test('makes a provisioned POST selectable only for a real source and an approved Live sandbox destination', () => {
  assert.equal(sandboxPostCandidate(sandboxPost), true)
  assert.equal(sandboxPostCandidate({ ...sandboxPost, sandboxPostDestinations: [] }), false)
  assert.equal(sandboxPostCandidate({ ...sandboxPost, method: 'PUT' }), false)
  assert.equal(sandboxPostAvailable(sandboxPost, liveSandbox, false), true)
  assert.equal(sandboxPostAvailable(sandboxPost, liveSandbox, true), false)
  assert.equal(sandboxPostAvailable(sandboxPost, { ...liveSandbox, mode: 'MOCK' }, false), false)
  assert.equal(sandboxPostAvailable(sandboxPost, { ...liveSandbox, environment: 'production' }, false), false)
  assert.equal(sandboxPostAvailable(sandboxPost, { ...liveSandbox, serverUrl: 'https://other.example.test' }, false), false)
  assert.equal(sandboxPostAvailable(sandboxPost, { ...liveSandbox, destinationConfirmed: false }, false), false)
})

test('requires individual POST approval with exact provisioned resource, peer and response projection', () => {
  const draft = { ...newDraft(sandboxPost, false), liveAllowed: true }
  assert.equal(draft.resourcePath, '/submit/test')
  assert.equal(draft.securityAlternative, '1')
  assert.equal(draft.sandboxPost, false)
  assert.throws(() => reviewPayload(sandboxPost, draft), /approve the sandbox POST/i)
  const approved = { ...draft, sandboxPost: true }
  assert.throws(() => reviewPayload(sandboxPost, { ...approved, resourcePath: '/submit/another' }), /provisioned resource/i)
  assert.throws(() => reviewPayload(sandboxPost, { ...approved, peers: '192.0.2.2' }), /provisioned peer/i)
  assert.throws(() => reviewPayload(sandboxPost, { ...approved, securityAlternative: '0' }), /bearer/i)
  assert.throws(() => reviewPayload(sandboxPost, { ...approved, outputPointers: [''] }), /\/ok/)
  const payload = reviewPayload(sandboxPost, approved)
  assert.equal(payload.sandboxPost, true)
  assert.deepEqual(payload.outputPointers, ['/ok'])
  assert.equal(reviewChanges(payload, { ...payload, sandboxPost: false, credentials: [] }), true)
})

test('preserves omitted, explicit null and exact sandbox POST JSON text', () => {
  const fields = { 'path:id': 'test' }
  const args = buildArguments(sandboxPost, fields)
  const withBody = body => verificationPayload(sandboxPost, 'A2A', 'LIVE', true, args, 'confirmation', body)
  assert.equal(Object.hasOwn(withBody(''), 'bodyJson'), false)
  assert.equal(withBody('null').bodyJson, 'null')
  const json = ' {"enabled":false,"values":[9007199254740993,0.10234567890123456789]} '
  assert.equal(withBody(json).bodyJson, json)
  assert.deepEqual(withBody(json).arguments, { parameters: { path: { id: 'test' } } })
})

test('rejects missing required, malformed and oversized sandbox POST request bodies', () => {
  const fields = { 'path:id': 'test' }
  const required = { ...sandboxPost, requestBody: { ...sandboxPost.requestBody, required: true } }
  const args = buildArguments(required, fields)
  const withBody = body => verificationPayload(required, 'A2A', 'LIVE', true, args, 'confirmation', body)
  assert.throws(() => withBody(' '), /body is required/i)
  assert.throws(() => withBody('{'), /valid JSON/i)
  assert.throws(() => withBody(JSON.stringify('é'.repeat(32768))), /64 KiB/)
  assert.throws(() => verificationPayload(required, 'A2A', 'LIVE', true, { body: null }, 'confirmation', '{}'), /one request body/i)
})

test('uses one protocol and one fresh confirmation for sandbox POST verification', () => {
  assert.deepEqual(verificationProtocols(['MCP', 'A2A'], 'BOTH', true), [])
  assert.deepEqual(verificationProtocols(['MCP', 'A2A'], 'A2A', true), ['A2A'])
  assert.deepEqual(verificationProtocols(['MCP', 'A2A'], 'BOTH', false), ['MCP', 'A2A'])
  assert.throws(() => verificationPayload(sandboxPost, 'A2A', 'LIVE', true, {}), /confirm/i)
  assert.throws(() => verificationPayload(sandboxPost, 'A2A', 'MOCK', true, {}, 'confirmation'), /confirm/i)
  assert.deepEqual(verificationPayload(sandboxPost, 'A2A', 'LIVE', true, { body: null }, 'confirmation'), {
    operation: 'submitSample', protocol: 'A2A', mode: 'LIVE', confirmedLive: true, confirmedPost: true,
    confirmationId: 'confirmation', arguments: { body: null },
  })
  assert.deepEqual(verificationPayload(operation, 'A2A', 'MOCK', false, {}), {
    operation: 'getProduct', protocol: 'A2A', mode: 'MOCK', confirmedLive: false, arguments: {},
  })
})

test('blocks export when any approved operation is a sandbox POST', () => {
  assert.equal(sandboxPostExportReason({ getProduct: {} }), undefined)
  assert.match(sandboxPostExportReason({ getProduct: {}, submitSample: { sandboxPost: true } }), /remove.*sandbox POST.*export/i)
})
