export const protocols = ['MCP', 'A2A'] as const
export type Protocol = typeof protocols[number]
export type Mode = 'MOCK' | 'LIVE'
export type Location = 'path' | 'query' | 'header' | 'cookie'
export type Group = 'path' | 'query' | 'headers' | 'cookies'
export const sandboxBodyLimit = 65_536

export type Json = null | boolean | number | string | Json[] | { [key: string]: Json }

export interface Parameter {
  name: string
  location: Location
  required: boolean
  style?: string
  explode?: boolean
  schema: { dialect: string; json: string }
}

export interface Operation {
  operationId: string
  method: string
  pathTemplate: string
  serverOptions: string[]
  provisionedPeers?: Record<string, string[]>
  provisionedCredentials?: Record<string, Record<string, string[]>>
  sandboxPostDestinations?: string[]
  sandboxPostResources?: Record<string, string[]>
  oauthClients?: Record<string, { clientId: string; tokenUrl: string; issuer: string; peers?: string[] }>
  tags?: string[]
  status: 'SUPPORTED' | 'REQUIRES_CONFIGURATION' | 'UNSUPPORTED'
  diagnostics: { code: string; message: string }[]
  parameters: Parameter[]
  requestBody?: { required: boolean; mediaType: string; schema: { dialect: string; json: string } } | null
  responses: { status: number; mediaType?: string; description?: string; schema?: { dialect: string; json: string } }[]
  security: {
    alternatives: Record<string, string[]>[]
    schemes: Record<string, { name?: string; type: string; location?: string; tokenUrl?: string }>
  }
}

export type FieldValues = Record<string, string>
export type ArgumentProfile = Partial<Record<Exclude<Group, 'path'>, Record<string, Json>>>
export type Arguments = { parameters?: Partial<Record<Group, Record<string, Json>>>; body?: Json }

export interface VerificationInput {
  operation: string
  protocol: Protocol
  mode: Mode
  confirmedLive: boolean
  arguments: Arguments
  confirmedPost?: true
  confirmationId?: string
  bodyJson?: string
}

export interface ReviewInput {
  operation: string
  serverUrl: string
  securityAlternative?: number
  confirmedNoAuthentication: boolean
  allowNonHeaderApiKeys: boolean
  protocols: Protocol[]
  resourcePath: string
  argumentProfile: ArgumentProfile
  outputPointers: string[]
  peers: string[]
  liveAllowed: boolean
  sandboxPost?: boolean
}

export interface Review extends Omit<ReviewInput, 'operation' | 'securityAlternative'> {
  securityAlternative?: number | null
  credentials: string[]
}

export interface ReportEntry {
  operation: string
  protocol: Protocol
  mode: Mode
  status: string
  attemptId?: string
  code?: string
  body?: Json
  httpStatus?: number
  upstreamStatus?: number
  elapsedMillis?: number
  digest?: string
  synthetic?: boolean
  method?: string
  resource?: string
  correlationId?: string
  outcome?: string
}

export interface StudioState {
  hosted?: boolean
  projectCheckoutEnabled?: boolean
  operations: Operation[]
  reviews: Record<string, Review>
  report: ReportEntry[]
  demo: boolean
  csrf: string
  source?: import('./wizard-fields').SourceSummary
  wizard?: { mode: Mode; agentName: string; protocols: Protocol[]; environment: string; serverUrl: string; destinationConfirmed: boolean; productionConfirmed: boolean }
  approvedSources?: string[]
  credentialStatus?: Record<string, Record<string, 'TEMPORARY' | 'REFERENCE'>>
  deploymentEnabled?: boolean
  runtimeImage?: string
  localAgentAvailable?: boolean
  localPackageAvailable?: boolean
  localAgent?: { agentCard?: string; a2a?: string; mcp?: string }
}

export interface Discovery {
  mcp?: Json
  a2a?: Json
  a2aCatalog?: Json
}

export interface ReviewDraft {
  serverUrl: string
  securityAlternative: string
  confirmedNoAuthentication: boolean
  allowNonHeaderApiKeys: boolean
  protocols: Protocol[]
  resourcePath: string
  resourcePathSource: 'declared' | 'synthetic' | 'edited'
  argumentProfile: FieldValues
  outputPointers: string[]
  peers: string
  liveAllowed: boolean
  sandboxPost: boolean
}

interface ScalarSchema {
  type: 'string' | 'integer' | 'number' | 'boolean'
  enum?: Json[]
  const?: Json
  format?: 'uri' | 'date' | 'date-time'
  default?: Json
  minimum?: number
  maximum?: number
  minLength?: number
  maxLength?: number
  exclusiveMinimum?: number | boolean
  exclusiveMaximum?: number | boolean
}

type ParameterSchema = ScalarSchema | { type: 'array'; items: ScalarSchema; const?: Json[]; default?: Json
  minItems?: number; maxItems?: number; uniqueItems?: boolean }

export const groupFor: Record<Location, Group> = { path: 'path', query: 'query', header: 'headers', cookie: 'cookies' }
export const groupLabels: Record<Group, string> = { path: 'Path', query: 'Query', headers: 'Headers', cookies: 'Cookies' }
export const fieldKey = ({ location, name }: Parameter) => `${location}:${name}`

export function parameterSchema(parameter: Parameter): ParameterSchema {
  return JSON.parse(parameter.schema.json) as ParameterSchema
}

export function sampleInput(parameter: Parameter): string {
  const schema = parameterSchema(parameter)
  if (schema.type === 'array') return JSON.stringify(schema.const ?? [sampleScalar(schema.items)])
  const sample = sampleScalar(schema)
  return typeof sample === 'string' ? sample : JSON.stringify(sample)
}

function sampleScalar(schema: ScalarSchema): Json {
  const example = schema.const ?? schema.enum?.[0] ?? schema.default
  if (example !== undefined) return example
  if (schema.format === 'uri') return 'urn:example:sample'
  if (schema.format === 'date') return '2026-01-01'
  if (schema.format === 'date-time') return '2026-01-01T00:00:00Z'
  return schema.type === 'string' ? 'sample' : schema.type === 'boolean' ? true : schema.minimum ?? schema.maximum ?? 1
}

export function typeLabel(parameter: Parameter): string {
  const schema = parameterSchema(parameter)
  return schema.type === 'array' ? `${schema.items.type}[]` : schema.type
}

function hasType(schema: ScalarSchema, value: unknown): boolean {
  if (schema.type === 'integer') return typeof value === 'number' && Number.isSafeInteger(value)
  if (schema.type === 'number') return typeof value === 'number' && Number.isFinite(value)
  return typeof value === schema.type
}

function typedValue(parameter: Parameter, input: string): Json {
  const schema = parameterSchema(parameter)
  if (schema.type === 'string') {
    if (schema.enum && !schema.enum.includes(input)) throw new Error(`Choose an allowed value for ${parameter.name}.`)
    if (input.length < (schema.minLength ?? 0) || input.length > (schema.maxLength ?? Infinity)) throw new Error(`Check the length of ${parameter.name}.`)
    return input
  }
  const type = typeLabel(parameter)
  const error = new Error(`${parameter.name} must be a valid ${schema.type === 'array' ? `JSON array of ${schema.items.type} values` : type}.`)
  let value: Json
  try {
    value = JSON.parse(input) as Json
  } catch {
    throw error
  }
  const valid = schema.type === 'array'
    ? Array.isArray(value) && value.every(item => hasType(schema.items, item))
    : hasType(schema, value)
  if (!valid) throw error
  if (schema.type !== 'array' && schema.enum && !schema.enum.includes(value)) throw new Error(`Choose an allowed value for ${parameter.name}.`)
  if (schema.type !== 'array' && typeof value === 'number' && (value < (schema.minimum ?? -Infinity) || value > (schema.maximum ?? Infinity))) {
    throw new Error(`Check the range of ${parameter.name}.`)
  }
  return value
}

export function isFixed(parameter: Parameter, profile: ArgumentProfile): boolean {
  const group = groupFor[parameter.location]
  return group !== 'path' && Object.hasOwn(profile[group] ?? {}, parameter.name)
}

function groupParameters(parameters: Parameter[], fields: FieldValues): Arguments['parameters'] {
  const entries: Partial<Record<Group, [string, Json][]>> = {}
  for (const parameter of parameters) {
    const field = fields[fieldKey(parameter)]
    if (field === undefined) {
      if (parameter.required) throw new Error(`${parameter.name} is required.`)
      continue
    }
    const group = groupFor[parameter.location]
    const ownEntries = entries[group] ??= []
    ownEntries.push([parameter.name, typedValue(parameter, field)])
  }
  return Object.fromEntries(Object.entries(entries).map(([group, values]) => [group, Object.fromEntries(values)]))
}

export function buildArguments(operation: Operation, fields: FieldValues, profile: ArgumentProfile = {}): Arguments {
  const parameters = { ...groupParameters(operation.parameters.filter(parameter => !isFixed(parameter, profile)), fields), ...profile }
  return Object.keys(parameters).length ? { parameters } : {}
}

export function reviewPayload(operation: Operation, draft: ReviewDraft): ReviewInput {
  const payload: ReviewInput = {
    operation: operation.operationId,
    serverUrl: draft.serverUrl.trim(),
    securityAlternative: draft.securityAlternative === '' ? undefined : Number(draft.securityAlternative),
    confirmedNoAuthentication: draft.confirmedNoAuthentication,
    allowNonHeaderApiKeys: draft.allowNonHeaderApiKeys,
    protocols: draft.protocols,
    resourcePath: draft.resourcePath.trim(),
    argumentProfile: groupParameters(operation.parameters.filter(parameter => parameter.location !== 'path'), draft.argumentProfile) ?? {},
    outputPointers: [...new Set(draft.outputPointers)].sort(),
    peers: draft.liveAllowed ? draft.peers.split(/\s+/).filter(Boolean) : [],
    liveAllowed: draft.liveAllowed,
  }
  if (operation.method === 'POST') {
    if (!draft.sandboxPost || !payload.liveAllowed || !sandboxPostCandidate(operation)) {
      throw new Error('Approve the sandbox POST to continue.')
    }
    if (!sandboxPostPaths(operation, payload.serverUrl).includes(payload.resourcePath)) {
      throw new Error('Choose a provisioned resource path for the sandbox POST.')
    }
    const peers = knownPeers(operation, payload.serverUrl)
    if (!peers.length || !sameValues([...payload.peers].sort(), [...peers].sort())) {
      throw new Error('Use the provisioned peers for the sandbox POST.')
    }
    if (payload.securityAlternative === undefined || !sandboxPostBearer(operation, payload.securityAlternative)) {
      throw new Error('Choose Bearer authentication for the sandbox POST.')
    }
    if (!sameValues(payload.outputPointers, ['/ok'])) throw new Error('Use /ok as the sandbox POST response field.')
    payload.sandboxPost = true
  } else if (!reviewablePath(payload.resourcePath) || payload.liveAllowed && draft.resourcePathSource === 'synthetic') {
    throw new Error(`Enter a concrete resource path for ${operation.operationId}.`)
  }
  return payload
}

function sameValues(one: Json, two: Json): boolean {
  if (one === two) return true
  if (one === null || two === null || typeof one !== 'object' || typeof two !== 'object') return false
  if (Array.isArray(one) || Array.isArray(two)) {
    return Array.isArray(one) && Array.isArray(two) && one.length === two.length && one.every((item, index) => sameValues(item, two[index]))
  }
  return Object.keys(one).length === Object.keys(two).length && Object.entries(one).every(([key, value]) => Object.hasOwn(two, key) && sameValues(value, two[key]))
}

export function reviewChanges(payload: ReviewInput, saved?: Review): boolean {
  return !saved || payload.serverUrl !== saved.serverUrl || payload.securityAlternative !== (saved.securityAlternative ?? undefined)
    || payload.confirmedNoAuthentication !== saved.confirmedNoAuthentication || payload.resourcePath !== saved.resourcePath
    || payload.allowNonHeaderApiKeys !== saved.allowNonHeaderApiKeys
    || Boolean(payload.sandboxPost) !== Boolean(saved.sandboxPost)
    || payload.liveAllowed !== saved.liveAllowed || !sameValues([...payload.protocols].sort(), [...saved.protocols].sort())
    || !sameValues(payload.outputPointers, saved.outputPointers) || !sameValues([...payload.peers].sort(), [...saved.peers].sort())
    || !sameValues(payload.argumentProfile, saved.argumentProfile)
}

export function knownPeers(operation: Operation, serverUrl: string): string[] {
  const peers = operation.provisionedPeers ?? {}
  return Object.hasOwn(peers, serverUrl) ? peers[serverUrl] : []
}

export function usesNoAuthentication(operation: Operation, selection: string): boolean {
  const { alternatives, schemes } = operation.security
  if (!alternatives.length) return !Object.keys(schemes).length
  const selected = selection === '' ? undefined : alternatives[Number(selection)]
  return selected !== undefined && !Object.keys(selected).length
}

export function sandboxPostCandidate(operation: Operation): boolean {
  return operation.method === 'POST' && operation.status !== 'UNSUPPORTED' && !!operation.sandboxPostDestinations?.length
}

export function sandboxPostPaths(operation: Operation, serverUrl: string): string[] {
  const resources = operation.sandboxPostResources ?? {}
  return operation.sandboxPostDestinations?.includes(serverUrl) && Object.hasOwn(resources, serverUrl) ? resources[serverUrl] : []
}

export function sandboxPostBearer(operation: Operation, index: number): boolean {
  const alternative = operation.security.alternatives[index]
  const names = Object.keys(alternative ?? {})
  return names.length === 1 && alternative[names[0]].length === 0 && operation.security.schemes[names[0]]?.type === 'bearer'
}

export function sandboxPostAvailable(operation: Operation, wizard: Pick<NonNullable<StudioState['wizard']>,
  'mode' | 'environment' | 'serverUrl' | 'destinationConfirmed'> | undefined, demo: boolean): boolean {
  return !demo && sandboxPostCandidate(operation) && wizard?.mode === 'LIVE' && wizard.environment === 'sandbox'
    && wizard.destinationConfirmed && !!sandboxPostPaths(operation, wizard.serverUrl).length && !!knownPeers(operation, wizard.serverUrl).length
}

export function verificationProtocols(enabled: Protocol[], selection: Protocol | 'BOTH', sandboxPost: boolean): Protocol[] {
  if (selection === 'BOTH') return sandboxPost ? [] : enabled
  return enabled.includes(selection) ? [selection] : []
}

export function verificationPayload(operation: Operation, protocol: Protocol, mode: Mode, confirmedLive: boolean, args: Arguments,
  confirmationId?: string, bodyText = ''): VerificationInput {
  const request = { operation: operation.operationId, protocol, mode, confirmedLive, arguments: args }
  if (operation.method !== 'POST') return request
  if (mode !== 'LIVE' || !confirmedLive || !confirmationId) throw new Error('Confirm the live sandbox POST before running it.')
  const approval: VerificationInput = { ...request, confirmedPost: true, confirmationId }
  if (new TextEncoder().encode(bodyText).length > sandboxBodyLimit) throw new Error('The JSON request body must fit within 64 KiB.')
  if (/^[\t\n\r ]*$/.test(bodyText)) {
    if (operation.requestBody?.required && args.body === undefined) throw new Error('The JSON request body is required.')
    return approval
  }
  if (args.body !== undefined) throw new Error('Send only one request body.')
  if (operation.requestBody?.mediaType !== 'application/json') throw new Error('This operation has no JSON request body.')
  try {
    JSON.parse(bodyText)
  } catch {
    throw new Error('Enter a valid JSON request body.')
  }
  return { ...approval, bodyJson: bodyText }
}

export function sandboxPostExportReason(reviews: Record<string, { sandboxPost?: boolean }>): string | undefined {
  if (Object.values(reviews).some(review => review.sandboxPost)) {
    return 'Remove all sandbox POST operations in Security to export a deployment or download the review.'
  }
}

function absoluteTemplate(operation: Operation, url: string): string {
  return new URL(url).pathname.replace(/\/$/, '') + operation.pathTemplate
}

function reviewablePath(path: string): boolean {
  return path.length <= 8192 && /^\/[A-Za-z0-9._~,%/-]*$/.test(path) && !path.includes('//')
    && !/(?:^|\/)\.{1,2}(?:\/|$)|%(?![A-F0-9]{2})|%(?:[01][A-F0-9]|25|2E|2F|5C|7F)/.test(path)
}

function pathValueAccepted(schema: ScalarSchema, value: Json): boolean {
  if (!hasType(schema, value) || schema.const !== undefined && value !== schema.const
    || schema.enum && !schema.enum.includes(value)) return false
  if (typeof value === 'string') {
    const length = [...value].length
    if (length < (schema.minLength ?? 0) || length > (schema.maxLength ?? Infinity)) return false
    if (schema.format === 'uri') return URL.canParse(value)
    if (schema.format === 'date' || schema.format === 'date-time') {
      const match = /^(\d{4}-\d{2}-\d{2})(.*)$/.exec(value)
      const date = match ? new Date(match[1]) : new Date(NaN)
      return !!match && Number.isFinite(date.valueOf()) && date.toISOString().startsWith(match[1]) &&
        (schema.format === 'date' ? !match[2] : /^T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/i.test(match[2]) &&
          Number.isFinite(Date.parse(value)))
    }
  }
  if (typeof value === 'number') {
    const minimum = schema.minimum ?? -Infinity
    const maximum = schema.maximum ?? Infinity
    const lower = typeof schema.exclusiveMinimum === 'number' ? schema.exclusiveMinimum : schema.exclusiveMinimum ? minimum : -Infinity
    const upper = typeof schema.exclusiveMaximum === 'number' ? schema.exclusiveMaximum : schema.exclusiveMaximum ? maximum : Infinity
    return value >= minimum && value <= maximum && value > lower && value < upper
  }
  return true
}

function pathSegments(parameter: Parameter, mock: boolean): Json[] {
  const schema = parameterSchema(parameter)
  const fixed = schema.type !== 'array' && schema.enum?.length === 1 ? schema.enum[0] : undefined
  const proposed = schema.default ?? schema.const ?? fixed
    ?? (mock ? schema.type === 'array' ? [sampleScalar(schema.items)] : sampleScalar(schema) : undefined)
  if (proposed === undefined) return []
  if (schema.type !== 'array') return pathValueAccepted(schema, proposed) ? [proposed] : []
  if (!Array.isArray(proposed) || proposed.length < (schema.minItems ?? 0) || proposed.length > (schema.maxItems ?? Infinity)
    || schema.uniqueItems && new Set(proposed).size !== proposed.length || schema.const && !sameValues(schema.const, proposed)
    || !proposed.every(item => pathValueAccepted(schema.items, item))) return []
  return proposed
}

function encodePathValue(value: Json): string {
  const text = String(value)
  if (!text || text === '.' || text === '..' || /[{}\/\\%\u0000-\u001f\u007f-\u009f]/.test(text)) return ''
  return encodeURIComponent(text).replace(/[!'()*]/g, character => `%${character.charCodeAt(0).toString(16).toUpperCase()}`)
}

export function suggestResourcePath(operation: Operation, url: string, mock = false): string {
  try {
    const server = new URL(url)
    if (!['https:', 'http:'].includes(server.protocol) || server.username || server.password || server.search || server.hash) return ''
    const template = absoluteTemplate(operation, url)
    const path = template.replace(/\{([^}]+)\}/g, (original, name: string) => {
      const parameter = operation.parameters.find(item => item.location === 'path' && item.name === name)
      if (!parameter || credentialField(name)) return original
      const segments = pathSegments(parameter, mock).map(encodePathValue)
      return segments.length && segments.every(Boolean) ? segments.join(',') : original
    })
    return reviewablePath(path) ? path : ''
  } catch {
    return ''
  }
}

type DraftResourcePath = Pick<ReviewDraft, 'resourcePath' | 'resourcePathSource'>

export function draftResourcePath(operation: Operation, serverUrl: string, mock: boolean,
  current?: DraftResourcePath & { serverUrl: string }): DraftResourcePath {
  if (current?.serverUrl.trim() === serverUrl.trim()) {
    const { resourcePath, resourcePathSource } = current
    if (resourcePathSource === 'edited' || resourcePathSource === 'declared' && !!resourcePath
      || resourcePathSource === 'synthetic' && mock) return { resourcePath, resourcePathSource }
  }
  const declared = suggestResourcePath(operation, serverUrl)
  if (declared || !mock) return { resourcePath: declared, resourcePathSource: 'declared' }
  const synthetic = suggestResourcePath(operation, serverUrl, true)
  return { resourcePath: synthetic, resourcePathSource: synthetic ? 'synthetic' : 'declared' }
}

interface ResponseShape {
  type?: string | string[]
  properties?: Record<string, ResponseShape>
  items?: ResponseShape
  writeOnly?: boolean
  format?: string
}

function credentialField(name: string): boolean {
  const words = name.replace(/([a-z0-9])([A-Z])/g, '$1 $2').toLowerCase().split(/[^a-z0-9]+/)
  const compact = words.join('')
  return words.some(word => ['authorization', 'credential', 'credentials', 'passcode', 'password', 'secret', 'token'].includes(word))
    || ['apikey', 'accesstoken', 'refreshtoken', 'idtoken', 'secretkey', 'clientsecret', 'privatekey'].includes(compact)
}

export function responseFields(operation: Operation): { pointer: string; label: string }[] {
  const fields = new Map<string, string>()
  const objects = new Set<string>()
  const blocked = new Set<string>()
  function walk(schema: ResponseShape, pointer: string, label: string) {
    if (schema.writeOnly || schema.format === 'password') {
      blocked.add(pointer)
      return
    }
    const type = Array.isArray(schema.type) ? schema.type[0] : schema.type
    if (type === 'object') {
      objects.add(pointer)
      for (const [name, child] of Object.entries(schema.properties ?? {})) {
        const childPointer = `${pointer}/${name.replaceAll('~', '~0').replaceAll('/', '~1')}`
        if (credentialField(name)) blocked.add(childPointer)
        else walk(child, childPointer, label ? `${label}.${name}` : name)
      }
    } else if (type === 'array' && schema.items) {
      walk(schema.items, pointer, label ? `${label}[]` : '')
    } else if (type && type !== 'array') {
      fields.set(pointer, label || 'Response value')
    }
  }
  operation.responses.filter(response => response.status >= 200 && response.status < 300 && response.schema).forEach(response => {
    walk(JSON.parse(response.schema!.json) as ResponseShape, '', '')
  })
  const excluded = [...blocked]
  return Array.from(fields).filter(([pointer]) => pointer.length <= 2048 && !objects.has(pointer) && !excluded.some(
    path => pointer === path || pointer.startsWith(`${path}/`))).slice(0, 32).map(([pointer, label]) => ({ pointer, label }))
}

export function pathArguments(operation: Operation, url: string, resourcePath: string): FieldValues {
  const segments = absoluteTemplate(operation, url).split('/')
  const selected = resourcePath.split('/')
  return Object.fromEntries(operation.parameters.filter(parameter => parameter.location === 'path').flatMap(parameter => {
    const raw = selected[segments.indexOf(`{${parameter.name}}`)]
    if (raw === undefined) return []
    const schema = parameterSchema(parameter)
    const value = schema.type === 'array' ? `[${raw.split(',').map(item => {
      const decoded = decodeURIComponent(item)
      return schema.items.type === 'string' ? JSON.stringify(decoded) : decoded
    }).join(',')}]` : decodeURIComponent(raw)
    return [[fieldKey(parameter), value]]
  }))
}

export function newDraft(operation: Operation, mock: boolean, saved?: Review): ReviewDraft {
  const post = sandboxPostCandidate(operation)
  const servers = post ? operation.sandboxPostDestinations ?? [] : operation.serverOptions
  const serverUrl = saved?.serverUrl ?? (servers.length === 1 ? servers[0] : '')
  const alternatives = operation.security.alternatives.flatMap((_, index) => !post || sandboxPostBearer(operation, index) ? [index] : [])
  const profile = saved?.argumentProfile ?? {}
  const savedPath = saved && {
    serverUrl, resourcePath: saved.resourcePath,
    resourcePathSource: !saved.liveAllowed && !suggestResourcePath(operation, serverUrl)
      && saved.resourcePath === suggestResourcePath(operation, serverUrl, true) ? 'synthetic' : 'edited',
  } satisfies DraftResourcePath & { serverUrl: string }
  const resource: DraftResourcePath = post
    ? { resourcePath: saved?.resourcePath ?? sandboxPostPaths(operation, serverUrl)[0] ?? '', resourcePathSource: 'declared' }
    : draftResourcePath(operation, serverUrl, mock, savedPath)
  const argumentProfile = Object.fromEntries(operation.parameters.filter(parameter => isFixed(parameter, profile)).map(parameter => {
    const group = groupFor[parameter.location] as Exclude<Group, 'path'>
    const value = profile[group]?.[parameter.name]
    return [fieldKey(parameter), typeof value === 'string' ? value : JSON.stringify(value)]
  }))
  return {
    serverUrl,
    securityAlternative: saved ? String(saved.securityAlternative ?? '') : alternatives.length === 1 ? String(alternatives[0]) : '',
    confirmedNoAuthentication: saved?.confirmedNoAuthentication ?? false,
    allowNonHeaderApiKeys: saved?.allowNonHeaderApiKeys ?? false,
    protocols: saved?.protocols ?? [...protocols],
    ...resource,
    argumentProfile,
    outputPointers: saved?.outputPointers ?? (post ? ['/ok'] : responseFields(operation).map(field => field.pointer)),
    peers: saved?.peers.length ? saved.peers.join('\n') : knownPeers(operation, serverUrl).join('\n'),
    liveAllowed: saved?.liveAllowed ?? false,
    sandboxPost: saved?.sandboxPost ?? false,
  }
}

export function reviewable(operation: Operation): boolean {
  return operation.status !== 'UNSUPPORTED' && ['GET', 'HEAD'].includes(operation.method)
}
