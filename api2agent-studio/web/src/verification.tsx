import { useState } from 'react'
import { JsonBlock, Mapping, Status, TypedFields } from './controls'
import { buildArguments, pathArguments } from './model'
import type { Arguments, Discovery, Mode, Operation, Protocol, ReportEntry, Review, StudioState } from './model'

interface VerificationProps {
  state: StudioState
  operation: Operation
  review: Review
  busy: boolean
  inspect: (mode: Mode) => Promise<Discovery | undefined>
  verify: (protocol: Protocol, mode: Mode, confirmedLive: boolean, args: () => Arguments) => Promise<ReportEntry | undefined>
  storeSecret: (scheme: string, value: string) => void
  download: () => void
  previous: () => void
}

function reportTone(status: string) {
  if (['PASS', 'PASSED', 'SUCCESS', 'VERIFIED'].includes(status)) return 'success'
  if (['FAIL', 'FAILED', 'ERROR', 'DENIED', 'BLOCKED'].includes(status)) return 'danger'
  return 'neutral'
}

function Report({ report, operations }: { report: ReportEntry[]; operations: Operation[] }) {
  return <div className="table-scroll" tabIndex={0}>
    <table>
      <caption className="sr-only">Operation verification outcomes</caption>
      <thead><tr><th scope="col">Operation</th><th scope="col">Protocol</th><th scope="col">Mode</th><th scope="col">Status</th><th scope="col">Duration</th></tr></thead>
      <tbody>{operations.flatMap(operation => {
        const entries = report.filter(entry => entry.operation === operation.operationId)
        return entries.length ? entries.map((entry, index) => <tr key={`${entry.operation}:${entry.protocol}:${entry.mode}:${index}`}>
          <td><code>{entry.operation}</code></td><td>{entry.protocol}</td><td>{entry.mode}</td>
          <td><Status tone={reportTone(entry.status)}>{entry.status}</Status>{entry.code && <small className="report-code">{entry.code}</small>}</td>
          <td>{entry.elapsedMillis === undefined ? '—' : `${entry.elapsedMillis} ms`}</td>
        </tr>) : [<tr key={operation.operationId}><td><code>{operation.operationId}</code></td><td>—</td><td>—</td><td><Status>Untested</Status></td><td>—</td></tr>]
      })}</tbody>
    </table>
  </div>
}

function Result({ result }: { result: ReportEntry }) {
  return <section className="section-block" aria-labelledby="result-heading" aria-live="polite">
    <div className="section-heading"><h3 id="result-heading">Invocation result</h3><Status tone={reportTone(result.status)}>{result.status}</Status></div>
    <dl className="trace">
      <div><dt>Protocol</dt><dd>{result.protocol} / {result.mode}</dd></div>
      {result.httpStatus !== undefined && <div><dt>Protocol HTTP status</dt><dd>{result.httpStatus}</dd></div>}
      {result.upstreamStatus !== undefined && <div><dt>Upstream status</dt><dd>{result.upstreamStatus}</dd></div>}
      {result.elapsedMillis !== undefined && <div><dt>Duration</dt><dd>{result.elapsedMillis} ms</dd></div>}
      {result.code && <div><dt>Result code</dt><dd><code>{result.code}</code></dd></div>}
      {result.digest && <div><dt>Digest</dt><dd><code>{result.digest}</code></dd></div>}
    </dl>
    {result.body !== undefined && <><h4>Sanitized response</h4><JsonBlock value={result.body} /></>}
  </section>
}

function ProtocolDiscovery({ discovery }: { discovery: Discovery }) {
  return <div className="discovery">
    {discovery.mcp !== undefined && <details className="section-details" open><summary>MCP tool schema</summary><JsonBlock value={discovery.mcp} /></details>}
    {discovery.a2a !== undefined && <details className="section-details" open={discovery.mcp === undefined}><summary>A2A Agent Card</summary><JsonBlock value={discovery.a2a} /></details>}
    {discovery.a2aCatalog !== undefined && <details className="section-details"><summary>A2A operation catalog</summary><JsonBlock value={discovery.a2aCatalog} /></details>}
  </div>
}

function TemporarySecrets({ review, busy, save }: { review: Review; busy: boolean; save: VerificationProps['storeSecret'] }) {
  const schemes = review.credentials
  if (!schemes.length) return null
  return <details className="section-details credentials">
    <summary>Temporary upstream credentials</summary>
    <p className="muted">Provide credentials for this local session. Configuration downloads exclude temporary credentials.</p>
    {schemes.map((scheme, index) => <form key={scheme} className="credential-form" autoComplete="off" onSubmit={event => {
      event.preventDefault()
      const form = event.currentTarget
      const input = form.elements.namedItem('credential') as HTMLInputElement
      const value = input.value
      input.value = ''
      save(scheme, value)
    }}>
      <div className="field">
        <label htmlFor={`credential-${index}`}>{scheme}</label>
        <input id={`credential-${index}`} type="password" name="credential" required autoComplete="off" spellCheck={false} disabled={busy} />
      </div>
      <button className="button secondary" disabled={busy}>Set credential</button>
    </form>)}
  </details>
}

export function Verification({ state, operation, review, busy, inspect, verify, storeSecret, download, previous }: VerificationProps) {
  const [mode, setMode] = useState<Mode>(state.demo ? 'MOCK' : 'LIVE')
  const [protocol, setProtocol] = useState<Protocol>(review.protocols.includes('MCP') ? 'MCP' : review.protocols[0])
  const [confirmedLive, setConfirmedLive] = useState(false)
  const [args, setArgs] = useState(() => pathArguments(operation, review.serverUrl, review.resourcePath))
  const [discovery, setDiscovery] = useState<Discovery>()
  const result = state.report.find(entry => entry.operation === operation.operationId && entry.mode === mode && entry.protocol === protocol && entry.status !== 'UNTESTED')
  const remaining = operation.parameters.filter(parameter => parameter.location === 'path')
  const available = mode === 'MOCK' ? state.demo : review.liveAllowed
  return <>
    <div className="verification-grid">
      <fieldset className="plain-fieldset" disabled={busy}>
        <legend className="form-legend">Execution mode</legend>
        <div className="mode-options">
          {(['MOCK', 'LIVE'] as const).map(option => <label key={option} className={`mode-option ${option === mode ? 'active-mode' : ''}`}>
            <input type="radio" name="mode" value={option} checked={mode === option} disabled={option === 'LIVE' ? !review.liveAllowed : !state.demo}
              onChange={() => { setMode(option); setConfirmedLive(false); setDiscovery(undefined) }} />{option === 'MOCK' ? 'Mock' : 'Live'}
          </label>)}
        </div>
      </fieldset>
      <div className="field protocol-field">
        <label htmlFor="test-protocol">Protocol</label>
        <select id="test-protocol" value={protocol} onChange={event => setProtocol(event.target.value as Protocol)} disabled={busy}>
          {review.protocols.map(option => <option key={option} value={option}>{option}</option>)}
        </select>
      </div>
    </div>
    <p className="muted mode-help">{mode === 'MOCK' ? 'Invoke the reviewed operation against a local fixture.' : available
      ? 'Send a read to the reviewed upstream using the approved peers.' : 'Live verification requires a provisioned sandbox and explicit approval in Permissions.'}</p>
    {mode === 'LIVE' && available && <TemporarySecrets review={review} busy={busy} save={storeSecret} />}
    <section className="section-block inspection" aria-labelledby="inspection-heading">
      <div className="section-heading"><h3 id="inspection-heading">Protocol discovery</h3>
        <button type="button" className="button secondary" disabled={busy} onClick={() => {
          setDiscovery(undefined)
          void inspect(mode).then(setDiscovery)
        }}>{discovery ? 'Refresh discovery' : 'Inspect protocols'}</button>
      </div>
      {discovery && <ProtocolDiscovery discovery={discovery} />}
      <details className="section-details"><summary>REST request mapping</summary><Mapping operation={operation} /></details>
    </section>
    <form className="section-block" onSubmit={event => {
      event.preventDefault()
      if (!available || mode === 'LIVE' && !confirmedLive) return
      void verify(protocol, mode, confirmedLive, () => buildArguments(operation, args, review.argumentProfile)).then(() => {
        if (mode === 'LIVE') setConfirmedLive(false)
      })
    }}>
      <h3>Request arguments</h3>
      <fieldset className="plain-fieldset" disabled={busy}>
        {remaining.length > 0 ? <TypedFields parameters={remaining} values={args} onChange={setArgs} /> : <p className="muted">This invocation needs no user arguments.</p>}
        {Object.keys(review.argumentProfile).length > 0 && <details className="section-details"><summary>Approved query, header, and cookie values</summary><JsonBlock value={review.argumentProfile} /></details>}
        {mode === 'LIVE' && available && <label className="check notice notice-warning"><input type="checkbox" required checked={confirmedLive}
          onChange={event => setConfirmedLive(event.target.checked)} />I authorize this live read to the reviewed upstream.</label>}
      </fieldset>
      <button className="button primary" disabled={busy || !available || (mode === 'LIVE' && !confirmedLive)}>Run {mode === 'MOCK' ? 'mock' : 'live'} verification</button>
    </form>
    {result && <Result result={result} />}
    <section className="section-block" aria-labelledby="report-heading">
      <div className="section-heading"><h3 id="report-heading">Verification report</h3>
        <button type="button" className="button secondary" disabled={busy} onClick={download}>Download configuration</button>
      </div>
      <Report report={state.report} operations={state.operations} />
    </section>
    <div className="step-actions"><button className="button secondary" type="button" disabled={busy} onClick={previous}>Back to permissions</button></div>
  </>
}
