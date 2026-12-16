export class StudioError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) {
    super(message)
  }
}

export class StudioConnectionError extends Error {
  constructor(message = 'The connection to Studio was interrupted. Keep the Studio terminal open and try again.') {
    super(message)
  }
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'DELETE'
  body?: unknown
  csrf?: string
  connectionFailure?: string
  signal?: AbortSignal
}

async function studioResponse(endpoint: string, options: RequestOptions, accept: string): Promise<Response> {
  const headers = new Headers({ Accept: accept })
  if (options.body !== undefined) headers.set('Content-Type', 'application/json')
  if (options.csrf) headers.set('X-Studio-CSRF', options.csrf)
  let response: Response
  try {
    response = await fetch(`/studio/api${endpoint}`, {
      method: options.method ?? 'GET', headers, credentials: 'same-origin', mode: 'same-origin',
      cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer',
      signal: options.signal,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    })
  } catch {
    throw new StudioConnectionError(options.connectionFailure)
  }
  if (!response.ok) {
    const error = await response.json().catch(() => ({})) as { code?: string; message?: string }
    throw new StudioError(response.status, error.code ?? '', error.message ?? `Studio request failed (HTTP ${response.status}).`)
  }
  return response
}

export async function studioRequest<T>(endpoint: string, options: RequestOptions = {}): Promise<T> {
  const response = await studioResponse(endpoint, options, 'application/json')
  if (response.status === 204) return undefined as T
  return response.json().catch(() => {
    throw new StudioConnectionError(options.connectionFailure)
  }) as Promise<T>
}

export async function recoverStudioResult<T>(request: () => Promise<T>, recover: () => Promise<T | undefined>): Promise<T> {
  try {
    return await request()
  } catch (failure) {
    if (!(failure instanceof StudioConnectionError)) throw failure
    const result = await recover()
    if (result === undefined) throw failure
    return result
  }
}

function temporaryStudioFailure(failure: unknown): boolean {
  return failure instanceof StudioConnectionError || failure instanceof StudioError
    && (failure.status === 408 || failure.code === 'SESSION_BUSY' || failure.code === 'STUDIO_BUSY')
}

export async function repeatStudioRequest<T>(request: () => Promise<T>, failureMessage: string,
  recover?: () => Promise<T | undefined>): Promise<T> {
  const delays = [0, 150, 500, 1250, 2500]
  if (recover) delays.push(5000)
  for (const delay of delays) {
    if (delay) await new Promise(resolve => setTimeout(resolve, delay))
    try {
      return await request()
    } catch (failure) {
      if (!temporaryStudioFailure(failure)) throw failure
      if (recover) {
        try {
          const result = await recover()
          if (result !== undefined) return result
        } catch (stateFailure) {
          if (!temporaryStudioFailure(stateFailure)) throw stateFailure
        }
      }
    }
  }
  throw new StudioConnectionError(failureMessage)
}

export async function readStudioStateAfterInterruption<T>(): Promise<T | undefined> {
  for (const delay of [0, 250, 750, 1500, 3000]) {
    if (delay) await new Promise(resolve => setTimeout(resolve, delay))
    try {
      return await studioRequest<T>('/state')
    } catch (failure) {
      if (failure instanceof StudioError && failure.status === 401) throw failure
      if (!(failure instanceof StudioConnectionError || failure instanceof StudioError && failure.code === 'SESSION_BUSY')) break
    }
  }
}

export async function downloadDeployment(settings: unknown, csrf: string) {
  const response = await studioResponse('/deployment', { method: 'POST', csrf, body: settings }, 'application/zip')
  const template = response.headers.get('Content-Disposition')?.includes('api2agent-deployment-template.zip')
  download(await response.blob(), template ? 'api2agent-deployment-template.zip' : 'api2agent-deployment.zip')
}

export async function downloadLocalAgent(csrf: string) {
  await studioRequest<void>('/local-package', {
    method: 'POST', csrf, body: {},
    connectionFailure: 'Studio could not prepare the download. Keep the Studio terminal open and try again.',
  })
  clickDownload('/studio/api/local-package', '')
}

export function downloadLocalConnection(connection: unknown) {
  download(new Blob([JSON.stringify(connection, null, 2) + '\n'], { type: 'application/json' }), 'api2agent-local-connection.json')
}
export function downloadA2aClient(source: string) {
  download(new Blob([source], { type: 'text/javascript;charset=UTF-8' }), 'call-a2a.mjs')
}

export function downloadExample(project: string, filename: string) {
  const bytes = Uint8Array.from(atob(project), character => character.charCodeAt(0))
  download(new Blob([bytes], { type: 'application/zip' }), filename)
}

export interface ProjectOrder {
  protocol: string
  language: string
  operations: string[]
  orderToken: string
}

export interface ProjectReceipt { sessionId: string; url: string }

export async function downloadExamples(order: ProjectOrder, receipt: ProjectReceipt, csrf: string) {
  const body = { ...order, sessionId: receipt.sessionId }
  const interrupted = 'The project download was interrupted. Retry with the same payment.'
  const response = await studioResponse('/examples.zip', { method: 'POST', csrf, body, connectionFailure: interrupted }, 'application/zip')
  const archive = await response.blob().catch(() => { throw new StudioConnectionError(interrupted) })
  download(archive, 'api2agent-' + order.protocol.toLowerCase() + '-' + order.language + '-projects.zip')
  const remaining = response.headers.get('X-Project-Downloads-Remaining')
  return remaining !== null && /^[0-2]$/.test(remaining) ? Number(remaining) : undefined
}
export function studioBootstrap(): string | null {
  return new URLSearchParams(window.location.hash.slice(1)).get('bootstrap')
}

export async function openStudioSession<T>(bootstrap: string): Promise<T> {
  function clearBootstrap() {
    if (studioBootstrap() === bootstrap) {
      window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search)
    }
  }
  try {
    const state = await studioRequest<T>('/session', {
      method: 'POST', body: { bootstrap }, signal: AbortSignal.timeout(5000),
    }).catch(async failure => {
      if (!(failure instanceof StudioConnectionError) && !(failure instanceof StudioError && failure.status === 401)) throw failure
      return studioRequest<T>('/state', { signal: AbortSignal.timeout(5000) }).catch(() => { throw failure })
    })
    clearBootstrap()
    return state
  } catch (failure) {
    if (failure instanceof StudioError && failure.status === 401) clearBootstrap()
    throw failure
  }
}

export function downloadConfiguration(configuration: unknown) {
  download(new Blob([JSON.stringify(configuration, null, 2) + '\n'], { type: 'application/json' }), 'api2agent-configuration.json')
}

function download(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob)
  clickDownload(url, filename)
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function clickDownload(url: string, filename: string) {
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  anchor.click()
}
