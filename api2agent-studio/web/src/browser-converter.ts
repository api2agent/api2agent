import { parseDocument } from 'yaml'
import type { QuickConversion, Language, QuickProtocol } from './quick-code'
import { renderProject } from './browser-project'

type ObjectValue = Record<string, unknown>
type Schema = { type: string; properties?: Record<string, Schema>; required?: string[]; items?: Schema; setting?: string } & ObjectValue
export type BrowserRoute = {
  operation: string; path: string; method: string; origin: string; summary: string; key: string
  rules: Record<string, { minimum: string; maximum: string } | { type: 'string' }>
  outputs: Record<string, ObjectValue | string>; profile: ObjectValue; settings: Set<string>
  properties: Record<string, Schema>; required: string[]; sample: ObjectValue
}

const credential = /authorization|credentials?|passcode|password|secret|token|cookie|api[^a-z0-9]*key|private[^a-z0-9]*key/i
const safe = Number.MAX_SAFE_INTEGER
const invalid = 'Use a valid OpenAPI 3.0 or 3.1 document with local references only.'

function check(ok: unknown, message = invalid): asserts ok {
  if (!ok) throw new Error(message)
}

function object(value: unknown): ObjectValue {
  check(value && typeof value === 'object' && !Array.isArray(value))
  return value as ObjectValue
}

function list(value: unknown): unknown[] {
  if (value === undefined) return []
  check(Array.isArray(value))
  return value
}

function name(value: unknown): string {
  check(typeof value === 'string' && /^[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}$/.test(value)
    && !Object.hasOwn(Object.prototype, value) && value !== 'prototype', 'Unsupported name.')
  return value
}

function parse(source: string) {
  try {
    check(new TextEncoder().encode(source).length <= 65536)
    const doc = parseDocument(source, { uniqueKeys: true, strict: true, stringKeys: true, prettyErrors: false })
    check(!doc.errors.length && !doc.warnings.length)
    const data = object(doc.toJS({ maxAliasCount: 0 }))
    const inspect = (value: unknown, depth: number) => {
      check(depth < 40)
      if (!value || typeof value !== 'object') return
      for (const [key, item] of Object.entries(value)) {
        check(!['__proto__', 'prototype', 'constructor'].includes(key))
        if (key === '$ref') check(typeof item === 'string' && item.startsWith('#/'))
        inspect(item, depth + 1)
      }
    }
    inspect(data, 0)
    check(typeof data.openapi === 'string' && /^3\.[01]\.\d+$/.test(data.openapi))
    object(data.info)
    object(data.paths)
    return data
  } catch {
    throw new Error(invalid)
  }
}

function resolver(root: ObjectValue) {
  let budget = 50000
  return function resolve(value: unknown, depth = 0): ObjectValue {
    check(--budget > 0 && depth < 16, 'Reference or schema limit exceeded.')
    const node = object(value)
    if (!Object.hasOwn(node, '$ref')) return node
    check(typeof node.$ref === 'string' && Object.keys(node).length === 1)
    let target: unknown = root
    for (const part of node.$ref.slice(2).split('/')) {
      const key = part.replaceAll('~1', '/').replaceAll('~0', '~')
      check(Object.hasOwn(object(target), key))
      target = object(target)[key]
    }
    return resolve(target, depth + 1)
  }
}

function server(value: unknown) {
  const candidates = list(value)
  check(candidates.length <= 1, 'Choose one HTTP or HTTPS server.')
  const raw = candidates.length ? object(candidates[0]).url : '/'
  check(typeof raw === 'string' && raw.length <= 512 && /^(?:https?:\/\/[a-zA-Z0-9.-]+(?::\d{1,5})?)?(?:\/[a-zA-Z0-9._~-]+)*\/?$/.test(raw)
    && raw && !raw.split('/').some(part => part === '.' || part === '..'), 'Use an HTTP(S) origin or a relative server path.')
  const uri = new URL(raw, 'https://example.test')
  return { origin: raw.startsWith('/') ? '' : uri.origin, prefix: uri.pathname.replace(/\/$/, '') }
}

function security(document: ObjectValue, security: unknown, route: BrowserRoute, resolve: ReturnType<typeof resolver>) {
  const options = list(security).map(object)
  if (!options.length || options.some(item => !Object.keys(item).length)) return
  const schemes = object(object(document.components).securitySchemes)
  for (const option of options) {
    const keys = Object.keys(option)
    if (keys.length !== 1) continue
    const scheme = resolve(schemes[name(keys[0])])
    if (scheme.type === 'apiKey' && scheme.in === 'header') {
      route.key = name(scheme.name)
      check(!/^(?:host|authorization|connection|transfer-encoding|content-length|cookie|proxy-.*|forwarded|x-forwarded-.*|content-type|accept)$/i.test(route.key))
      route.settings.add('AGENT_UPSTREAM_API_KEY')
      return
    }
    if (scheme.type === 'oauth2' || (scheme.type === 'http' && scheme.scheme === 'bearer')) {
      route.profile.bearer = true
      route.settings.add('AGENT_UPSTREAM_ACCESS_TOKEN')
      return
    }
  }
  throw new Error('Requires a header API key, bearer token or OAuth access token.')
}

function setting(field: string, settings: Set<string>) {
  const key = /^password$/i.test(field) ? 'PASSWORD' : /^api_key$/i.test(field) ? 'API_KEY'
    : 'PARAMETER_' + field.replace(/([a-z0-9])([A-Z])/g, '$1_$2').replace(/[^A-Za-z0-9]+/g, '_').toUpperCase()
  settings.add('AGENT_UPSTREAM_' + key)
  return 'AGENT_UPSTREAM_' + key
}

function sample(schema: Schema): unknown {
  if (Array.isArray(schema.enum)) return schema.enum[0]
  if (schema.type === 'object') return Object.fromEntries((schema.required ?? []).map(key => [key, sample(schema.properties![key])]))
  if (schema.type === 'array') return [sample(schema.items!)]
  if (schema.type === 'integer') return Math.min(Number(schema.maximum), Math.max(Number(schema.minimum), 1))
  if (schema.type === 'boolean') return true
  if (schema.format === 'date') return '2026-01-01'
  if (schema.format === 'date-time') return '2026-01-01T00:00:00Z'
  if (schema.format === 'uri') return 'https://example.test'
  return 'example'
}

function expose(schema: Schema): Schema {
  if (schema.items) return { ...schema, items: expose(schema.items) }
  if (!schema.properties) return schema
  const properties = Object.fromEntries(Object.entries(schema.properties).filter(([, s]) => !s.setting).map(([k, s]) => [k, expose(s)]))
  return { ...schema, properties, required: schema.required?.filter(key => Object.hasOwn(properties, key)) }
}

function build(document: ObjectValue, path: string, method: string, item: ObjectValue, op: ObjectValue,
               id: string, resolve: ReturnType<typeof resolver>): BrowserRoute {
  const { origin, prefix } = server(op.servers ?? item.servers ?? document.servers)
  check(/^\/[a-zA-Z0-9._~/{\}-]*$/.test(path) && path.length <= 1024 && !path.includes('//')
    && !path.split('/').some(part => part === '.' || part === '..'), 'Unsupported path.')
  const fields = [...path.matchAll(/\{([\w.-]+)\}/g)].map(match => name(match[1]))
  check(!/[{}]/.test(path.replace(/\{[\w.-]+\}/g, '')))
  const profile: ObjectValue = {}
  const settings = new Set<string>()
  const route: BrowserRoute = { operation: name(id), path: prefix + path, method, origin, key: '', profile, settings,
    summary: typeof op.summary === 'string' ? op.summary : id, rules: {}, outputs: {}, properties: {}, required: [], sample: {} }
  security(document, Object.hasOwn(op, 'security') ? op.security : document.security, route, resolve)
  let budget = 512
  function shape(value: unknown, depth = 0): Schema {
    check(--budget >= 0 && depth < 12, 'Request schema exceeds the example limit.')
    const raw = resolve(value)
    check(Object.keys(raw).every(k => ['type','format','minimum','maximum','enum','properties','items','required','additionalProperties',
      'description','title','example','examples','xml','default','minLength','maxLength','minItems','maxItems'].includes(k)), 'Unsupported request constraint.')
    const type = name(raw.type)
    check(['string','boolean','integer','object','array'].includes(type), 'Unsupported request type.')
    const result: Schema = { type }
    if (raw.format) {
      check((type === 'integer' ? ['int32','int64'] : ['date','date-time','uri']).includes(name(raw.format)))
      result.format = raw.format
    }
    if (raw.enum) {
      const values = list(raw.enum)
      check(values.length && values.every(v => type === 'integer' ? Number.isSafeInteger(v) : typeof v === type && (type === 'string' || type === 'boolean')))
      result.enum = values
    }
    for (const k of ['minLength','maxLength','minItems','maxItems']) {
      if (raw[k] !== undefined) {
        check(Number.isSafeInteger(raw[k]) && Number(raw[k]) >= 0)
        result[k] = raw[k]
      }
    }
    if (type === 'integer') {
      const int32 = raw.format === 'int32'
      const min = raw.minimum ?? (int32 ? -2147483648 : -safe)
      const max = raw.maximum ?? (int32 ? 2147483647 : safe)
      check(typeof min === 'number' && typeof max === 'number' && Number.isSafeInteger(min) && Number.isSafeInteger(max) && min <= max)
      result.minimum = min
      result.maximum = max
    }
    if (type === 'array') result.items = shape(raw.items, depth + 1)
    if (type === 'object') {
      check(!raw.additionalProperties, 'Unsupported additional request properties.')
      result.additionalProperties = false
      const properties: Record<string, Schema> = {}
      for (const [k, child] of Object.entries(object(raw.properties ?? {}))) {
        const field = shape(child, depth + 1)
        if (credential.test(k)) {
          check(field.type === 'string' && !field.enum)
          field.setting = setting(k, settings)
        }
        properties[name(k)] = field
      }
      result.properties = properties
      result.required = list(raw.required).map(name)
      check(new Set(result.required).size === result.required.length && result.required.every(k => Object.hasOwn(properties, k)))
    }
    check(JSON.stringify(result).length <= 24000, 'Request schema is too large.')
    return result
  }

  const session = /\/(?:log(?:in|out)|sign-?(?:in|out))\/?$/i.test(path)
  const inputs = new Map<string, ObjectValue>()
  for (const entry of [...list(item.parameters), ...list(op.parameters)]) {
    const input = resolve(entry)
    const field = name(input.name)
    check(field !== 'body' && (!inputs.has(field) || inputs.get(field)?.in === input.in))
    inputs.set(field, input)
  }
  for (const [field, input] of inputs) {
    const schema = shape(input.schema)
    const secret = credential.test(field)
    if (input.in === 'path') {
      check(!secret && fields.includes(field) && input.required === true && !schema.enum
        && (!input.style || input.style === 'simple'), 'Unsupported path parameter.')
      if (schema.type === 'integer') {
        route.rules[field] = { minimum: String(schema.minimum), maximum: String(schema.maximum) }
      } else {
        check(schema.type === 'string' && Object.keys(schema).length === 1)
        route.rules[field] = { type: 'string' }
        Object.assign(schema, { minLength: 1, maxLength: 128, pattern: '^(?!\\.{1,2}$)[A-Za-z0-9._~-]+$' })
      }
    } else {
      const query = input.in === 'query'
      check(query || input.in === 'header' && /^api[_-]?key$/i.test(field), 'Unsupported parameter location.')
      check(!input.allowReserved && (!input.style || input.style === (query ? 'form' : 'simple')))
      check(schema.type === 'string' || !secret && schema.type === 'array' && schema.items?.type === 'string')
      const group = query ? 'query' : 'headers'
      const rules = object(profile[group] ??= {})
      const rule: ObjectValue = { schema, required: Boolean(input.required || session && secret), explode: input.explode ?? query }
      rules[field] = rule
      if (secret) {
        check(!schema.enum && schema.type === 'string')
        rule.setting = setting(field, settings)
        continue
      }
    }
    route.properties[field] = schema
    if (input.required) route.required.push(field)
    if (input.required || session) route.sample[field] = sample(schema)
  }
  check(fields.every(k => Object.hasOwn(route.rules, k)), 'Missing path parameter.')
  if (op.requestBody) {
    check(!['GET', 'HEAD'].includes(method))
    const request = resolve(op.requestBody)
    const content = object(request.content)
    const mediaType = content['application/json'] ? 'application/json' : 'application/octet-stream'
    check(content[mediaType], 'Choose a JSON or binary request body.')
    const binary = mediaType === 'application/octet-stream'
    const schema = binary ? { type: 'string', format: 'byte' } : shape(object(content[mediaType]).schema)
    profile.body = { mediaType, schema, required: Boolean(request.required) }
    route.properties.body = expose(schema)
    if (request.required) route.required.push('body')
    route.sample.body = binary ? 'ZXhhbXBsZQ==' : sample(route.properties.body)
  }
  if (session || !['GET', 'HEAD'].includes(method)) profile.sensitive = true
  if (settings.size) profile.requiresHttps = true
  if (settings.size || profile.sensitive) profile.callerProtected = true
  for (const [status, response] of Object.entries(object(op.responses))) {
    if (!/^2\d\d$/.test(status)) continue
    const json = object(resolve(response).content ?? {})['application/json']
    const schema = json && object(json).schema ? resolve(object(json).schema) : {}
    const array = schema.type === 'array'
    const output = array ? resolve(schema.items) : schema
    const projection: ObjectValue = {}
    for (const [k, child] of Object.entries(object(output.properties ?? {}))) {
      if (credential.test(k)) continue
      const type = resolve(child).type
      if (typeof type === 'string' && ['string','integer','number','boolean'].includes(type)) projection[name(k)] = type
    }
    const map = schema.additionalProperties && typeof schema.additionalProperties === 'object' && !schema.properties
      && object(schema.additionalProperties).type === 'integer' && object(schema.additionalProperties).format === 'int32'
    route.outputs[status] = session ? {} : map ? 'int32-map' : array ? { $array: projection } : projection
  }
  check(Object.keys(route.outputs).length, 'Declare an explicit success status.')
  check(JSON.stringify(route).length <= 50000, 'Operation exceeds the example limit.')
  return route
}

export function convert(input: { source: string; language: Language; protocol: QuickProtocol; operation?: string }): QuickConversion {
  const doc = parse(input.source)
  const resolve = resolver(doc)
  const result: QuickConversion = { mappings: [], excluded: [] }
  let selected: BrowserRoute | undefined
  const ids = new Set<string>()
  for (const [path, node] of Object.entries(object(doc.paths))) {
    const item = resolve(node)
    for (const [verb, value] of Object.entries(item)) {
      if (!/^(get|put|post|patch|delete|head|options|trace)$/.test(verb)) continue
      check(ids.size < 256, 'Use up to 256 operations.')
      const method = verb.toUpperCase()
      const op = object(value)
      const operation = typeof op.operationId === 'string' ? op.operationId : verb + '_' + path.replace(/\W+/g, '_')
      check(!ids.has(operation), 'Operation IDs must be unique.')
      ids.add(operation)
      try {
        check(!['OPTIONS', 'TRACE'].includes(method), 'Unsupported HTTP method.')
        const route = build(doc, path, method, item, op, operation, resolve)
        result.mappings.push({ operation, method, path: route.path })
        if (input.operation ? input.operation === operation : !selected || selected.profile.callerProtected && !route.profile.callerProtected) selected = route
      } catch (error) {
        result.excluded.push({ method, path, operation, reason: error instanceof Error ? error.message : invalid })
      }
    }
  }
  return selected ? { ...result, ...renderProject(selected, object(doc.info), input.protocol, input.language) } : result
}
