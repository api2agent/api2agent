import { useState } from 'react'
import { JsonBlock } from './controls'
import { StudioIcon } from './studio-icons'
import type { Arguments, Json, Protocol } from './model'

export interface LocalAgentAddresses {
  agentCard?: string
  a2a?: string
  mcp?: string
}

export interface LocalAgentActions {
  addresses?: LocalAgentAddresses
  canDownload: boolean
  start: () => void
  stop: () => void
  download: () => void
  connection: () => void
  call: (protocol: Protocol, args: Arguments) => Promise<Json | undefined>
}

export function LocalAgentPanel({ local, busy, path, argumentsFor }: {
  local: LocalAgentActions; busy: boolean; path: string; argumentsFor: () => Arguments
}) {
  const [result, setResult] = useState<Json>()
  const [error, setError] = useState('')
  const addresses = local.addresses
  const protocol = addresses?.a2a ? 'A2A' : 'MCP'

  async function call() {
    setError('')
    setResult(undefined)
    try {
      const report = await local.call(protocol, argumentsFor())
      setResult(report && typeof report === 'object' && !Array.isArray(report) && report.status === 'PASSED'
        ? report.body ?? report : report)
    } catch (failure) {
      setError((failure as Error).message)
    }
  }

  return <section className="test-results" aria-label="Local agent">
    <h2>Run your agent locally</h2>
    <div className="wizard-inline-actions">
      {addresses ? <button className="button secondary" type="button" disabled={busy} onClick={() => {
        setResult(undefined)
        setError('')
        local.stop()
      }}>Stop local agent</button>
        : <button className="button primary" type="button" disabled={busy} onClick={local.start}><StudioIcon name="play" />Start local agent</button>}
      {local.canDownload && <button className="button secondary" type="button" disabled={busy} onClick={local.download}>
        <StudioIcon name="download" />Download agent</button>}
    </div>
    {addresses && <>
      <dl className="trace">
        {addresses.agentCard && <div><dt>Agent Card URL</dt><dd><code>{addresses.agentCard}</code></dd></div>}
        {addresses.a2a && <div><dt>A2A endpoint</dt><dd><code>{addresses.a2a}</code></dd></div>}
        {addresses.mcp && <div><dt>MCP endpoint</dt><dd><code>{addresses.mcp}</code></dd></div>}
      </dl>
      <div className="wizard-inline-actions">
        <button className="button secondary" type="button" disabled={busy} onClick={() => { void call() }}>
          Run Live {protocol} call to {path}
        </button>
        <button className="button quiet" type="button" disabled={busy} onClick={local.connection}>Download temporary connection</button>
      </div>
      {error && <p className="notice notice-error" role="alert">{error}</p>}
      {result !== undefined && <JsonBlock value={result} />}
    </>}
  </section>
}
