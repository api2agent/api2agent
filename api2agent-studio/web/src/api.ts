export class StudioError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) {
    super(message)
  }
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'DELETE'
  body?: unknown
  csrf?: string
  connectionFailure?: string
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
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    })
  } catch {
    throw new Error(options.connectionFailure ?? 'The connection to Studio was interrupted. Keep the Studio terminal open and try again.')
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
  return response.json().catch(failure => {
    throw options.connectionFailure ? new Error(options.connectionFailure) : failure
  }) as Promise<T>
}

export async function downloadDeployment(settings: unknown, csrf: string) {
  const response = await studioResponse('/deployment', { method: 'POST', csrf, body: settings }, 'application/zip')
  const template = response.headers.get('Content-Disposition')?.includes('api2agent-deployment-template.zip')
  download(await response.blob(), template ? 'api2agent-deployment-template.zip' : 'api2agent-deployment.zip')
}

export async function downloadLocalAgent(csrf: string) {
  const interrupted = 'Local agent download was interrupted. Keep the Studio terminal open and click Download agent again.'
  const request = () => studioResponse('/local-package', {
    method: 'POST', csrf, body: {}, connectionFailure: interrupted,
  }, 'application/zip')
  const response = await request()
  const archive = await response.blob().catch(async () => {
    const retry = await request()
    return retry.blob().catch(() => { throw new Error(interrupted) })
  })
  download(archive, 'api2agent-local.zip')
}

export function downloadLocalConnection(connection: unknown) {
  download(new Blob([JSON.stringify(connection, null, 2) + '\n'], { type: 'application/json' }), 'api2agent-local-connection.json')
}
export function takeBootstrap(): string | null {
  const fragment = new URLSearchParams(window.location.hash.slice(1))
  if (!fragment.has('bootstrap')) return null
  const bootstrap = fragment.get('bootstrap')
  window.history.replaceState(null, '', window.location.pathname + window.location.search)
  return bootstrap
}

export function downloadConfiguration(configuration: unknown) {
  download(new Blob([JSON.stringify(configuration, null, 2) + '\n'], { type: 'application/json' }), 'api2agent-configuration.json')
}

function download(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  anchor.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
