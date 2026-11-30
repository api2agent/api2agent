export const protocols = ['MCP', 'A2A'] as const
export type Protocol = typeof protocols[number]
export type Mode = 'MOCK' | 'LIVE'
export type Location = 'path' | 'query' | 'header' | 'cookie'
export type Group = 'path' | 'query' | 'headers' | 'cookies'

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
  status: 'SUPPORTED' | 'REQUIRES_CONFIGURATION' | 'UNSUPPORTED'
  diagnostics: { code: string; message: string }[]
  parameters: Parameter[]
  responses: { status: number; mediaType?: string; description: string }[]
  security: {
    alternatives: Record<string, string[]>[]
    schemes: Record<string, { name?: string; type: string; location?: string; tokenUrl?: string }>
  }
}

export type FieldValues = Record<string, string>
export type ArgumentProfile = Partial<Record<Exclude<Group, 'path'>, Record<string, Json>>>
export type Arguments = { parameters?: Partial<Record<Group, Record<string, Json>>> }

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
  code?: string
  body?: Json
  httpStatus?: number
  upstreamStatus?: number
  elapsedMillis?: number
  digest?: string
}

export interface StudioState {
  operations: Operation[]
  reviews: Record<string, Review>
  report: ReportEntry[]
  demo: boolean
  csrf: string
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
  argumentProfile: FieldValues
  outputPointers: string
  peers: string
  liveAllowed: boolean
}

interface ScalarSchema {
  type: 'string' | 'integer' | 'number' | 'boolean'
}

type ParameterSchema = ScalarSchema | { type: 'array'; items: ScalarSchema }

export const groupFor: Record<Location, Group> = { path: 'path', query: 'query', header: 'headers', cookie: 'cookies' }
export const groupLabels: Record<Group, string> = { path: 'Path', query: 'Query', headers: 'Headers', cookies: 'Cookies' }
export const fieldKey = ({ location, name }: Parameter) => `${location}:${name}`

export function parameterSchema(parameter: Parameter): ParameterSchema {
  return JSON.parse(parameter.schema.json) as ParameterSchema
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
  if (schema.type === 'string') return input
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
  return {
    operation: operation.operationId,
    serverUrl: draft.serverUrl.trim(),
    securityAlternative: draft.securityAlternative === '' ? undefined : Number(draft.securityAlternative),
    confirmedNoAuthentication: draft.confirmedNoAuthentication,
    allowNonHeaderApiKeys: draft.allowNonHeaderApiKeys,
    protocols: draft.protocols,
    resourcePath: draft.resourcePath.trim(),
    argumentProfile: groupParameters(operation.parameters.filter(parameter => parameter.location !== 'path'), draft.argumentProfile) ?? {},
    outputPointers: [...new Set(draft.outputPointers.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
      .map(pointer => pointer === '""' ? '' : pointer))].sort(),
    peers: draft.liveAllowed ? draft.peers.split(/\s+/).filter(Boolean) : [],
    liveAllowed: draft.liveAllowed,
  }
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
    || payload.liveAllowed !== saved.liveAllowed || !sameValues([...payload.protocols].sort(), [...saved.protocols].sort())
    || !sameValues(payload.outputPointers, saved.outputPointers) || !sameValues([...payload.peers].sort(), [...saved.peers].sort())
    || !sameValues(payload.argumentProfile, saved.argumentProfile)
}

export function knownPeers(operation: Operation, serverUrl: string): string[] {
  const peers = operation.provisionedPeers ?? {}
  return Object.hasOwn(peers, serverUrl) ? peers[serverUrl] : []
}

function absoluteTemplate(operation: Operation, url: string): string {
  return new URL(url).pathname.replace(/\/$/, '') + operation.pathTemplate
}

export function suggestResourcePath(operation: Operation, url: string, demo = false): string {
  if (!url) return ''
  const template = absoluteTemplate(operation, url)
  const pathname = demo ? template.replaceAll('{id}', 'p-1') : template
  return pathname.includes('{') ? '' : pathname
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

export function newDraft(operation: Operation, demo: boolean, saved?: Review): ReviewDraft {
  const serverUrl = saved?.serverUrl ?? (operation.serverOptions.length === 1 ? operation.serverOptions[0] : '')
  const profile = saved?.argumentProfile ?? {}
  const argumentProfile = Object.fromEntries(operation.parameters.filter(parameter => isFixed(parameter, profile)).map(parameter => {
    const group = groupFor[parameter.location] as Exclude<Group, 'path'>
    const value = profile[group]?.[parameter.name]
    return [fieldKey(parameter), typeof value === 'string' ? value : JSON.stringify(value)]
  }))
  return {
    serverUrl,
    securityAlternative: saved ? String(saved.securityAlternative ?? '') : operation.security.alternatives.length === 1 ? '0' : '',
    confirmedNoAuthentication: saved?.confirmedNoAuthentication ?? false,
    allowNonHeaderApiKeys: saved?.allowNonHeaderApiKeys ?? false,
    protocols: saved?.protocols ?? [...protocols],
    resourcePath: saved?.resourcePath ?? suggestResourcePath(operation, serverUrl, demo),
    argumentProfile,
    outputPointers: saved?.outputPointers.map(pointer => pointer === '' ? '""' : pointer).join('\n') ?? (demo ? '/id' : ''),
    peers: saved?.peers.length ? saved.peers.join('\n') : knownPeers(operation, serverUrl).join('\n'),
    liveAllowed: saved?.liveAllowed ?? false,
  }
}

export function reviewable(operation: Operation): boolean {
  return operation.status !== 'UNSUPPORTED' && ['GET', 'HEAD'].includes(operation.method)
}
