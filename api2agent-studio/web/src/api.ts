export class StudioError extends Error {
  constructor(readonly status: number, readonly code: string, message: string) {
    super(message)
  }
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'DELETE'
  body?: unknown
  csrf?: string
}

export async function studioRequest<T>(endpoint: string, options: RequestOptions = {}): Promise<T> {
  const headers = new Headers({ Accept: 'application/json' })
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
    throw new Error('Studio could not reach the local runtime. Check that it is running and try again.')
  }
  if (!response.ok) {
    const error = await response.json().catch(() => ({})) as { code?: string; message?: string }
    throw new StudioError(response.status, error.code ?? '', error.message ?? `Studio request failed (HTTP ${response.status}).`)
  }
  return response.status === 204 ? undefined as T : await response.json() as T
}

export function takeBootstrap(): string | null {
  const fragment = new URLSearchParams(window.location.hash.slice(1))
  if (!fragment.has('bootstrap')) return null
  const bootstrap = fragment.get('bootstrap')
  window.history.replaceState(null, '', window.location.pathname + window.location.search)
  return bootstrap
}

export function downloadConfiguration(configuration: unknown) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(configuration, null, 2) + '\n'], { type: 'application/json' }))
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = 'api2agent-configuration.json'
  anchor.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
