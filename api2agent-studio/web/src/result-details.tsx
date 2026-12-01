import { useId, useRef, useState } from 'react'
import { JsonBlock, Status } from './controls'
import type { Discovery, Json, Operation, ReportEntry, StudioState } from './model'

export interface ReportEvidence extends ReportEntry {
  method?: string
  resource?: string
  correlationId?: string
  outcome?: string
  requestPreview?: Json
}

type Outcome = 'PASS' | 'FAIL' | 'NOT TESTED' | 'NOT APPLICABLE'

export function testOutcome(entry?: ReportEntry): Outcome {
  switch (entry?.status) {
    case 'PASSED': return 'PASS'
    case 'FAILED': return 'FAIL'
    case 'NOT_APPLICABLE': return 'NOT APPLICABLE'
    default: return 'NOT TESTED'
  }
}

export function ResultIcon({ type }: { type: Outcome | 'route' }) {
  const path = type === 'PASS' ? 'm5 12 4 4L19 6' : type === 'FAIL' ? 'm7 7 10 10M17 7 7 17'
    : type === 'route' ? 'M3 6h7M3 18h7m4-12h7m-7 12h7M10 6l4 6-4 6m4-12-4 6 4 6'
      : 'M7 12h10'
  return <svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" strokeWidth="1.8"
    strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d={path} /></svg>
}

export function OutcomeLabel({ entry }: { entry?: ReportEntry }) {
  const outcome = testOutcome(entry)
  return <Status tone={outcome === 'PASS' ? 'success' : outcome === 'FAIL' ? 'danger' : 'neutral'}>
    <ResultIcon type={outcome} /> {outcome}
  </Status>
}

export function VerificationReport({ state }: { state: StudioState }) {
  const entries = state.report
  if (!entries.length) return <p className="muted">No operation has been tested.</p>
  return <div className="table-scroll" tabIndex={0}>
    <table>
      <caption className="sr-only">Operation verification outcomes</caption>
      <thead><tr><th scope="col">Operation</th><th scope="col">Protocol</th><th scope="col">Mode</th><th scope="col">Result</th><th scope="col">Time</th></tr></thead>
      <tbody>{entries.map(entry => {
        const operation = state.operations.find(item => item.operationId === entry.operation)
        return <tr key={`${entry.operation}:${entry.protocol}:${entry.mode}`}>
          <td><code>{operation?.pathTemplate ?? entry.operation}</code></td>
          <td>{entry.protocol}</td><td>{entry.mode === 'MOCK' ? 'Mock' : 'Live'}</td><td><OutcomeLabel entry={entry} /></td>
          <td>{entry.elapsedMillis === undefined ? '—' : `${entry.elapsedMillis} ms`}</td>
        </tr>
      })}</tbody>
    </table>
  </div>
}

export function CopyJson({ value, label = 'Copy' }: { value: Json; label?: string }) {
  const [message, setMessage] = useState('')
  async function copy() {
    try {
      await navigator.clipboard.writeText(JSON.stringify(value, null, 2))
      setMessage('Copied.')
    } catch {
      setMessage('Select the text to copy it.')
    }
  }
  return <div className="copy-actions">
    <button type="button" className="button secondary" onClick={() => { void copy() }}>{label}</button>
    <span role="status">{message}</span>
  </div>
}

export function ProtocolContracts({ discovery }: { discovery: Discovery }) {
  return <div className="discovery">
    {discovery.mcp !== undefined && <details className="section-details"><summary>MCP tool schema</summary><JsonBlock value={discovery.mcp} /><CopyJson value={discovery.mcp} /></details>}
    {discovery.a2a !== undefined && <details className="section-details"><summary>A2A Agent Card</summary><JsonBlock value={discovery.a2a} /><CopyJson value={discovery.a2a} /></details>}
    {discovery.a2aCatalog !== undefined && <details className="section-details"><summary>A2A operation catalog</summary><JsonBlock value={discovery.a2aCatalog} /><CopyJson value={discovery.a2aCatalog} /></details>}
  </div>
}

export function resultGuidance(result: ReportEntry) {
  if (result.code === 'OUTCOME_UNKNOWN' || result.outcome === 'OUTCOME_UNKNOWN') {
    return 'The sandbox may have applied the write. Check its state before sending another POST.'
  }
  if (result.upstreamStatus === 401) return 'The API rejected the credentials. Check the Connection step.'
  if (result.upstreamStatus === 403) return 'The API refused access to this resource. Check upstream permissions.'
  if (result.upstreamStatus === 404) return 'The API could not find this resource. Review the identifier in Security.'
  if (result.upstreamStatus === 429) return 'The API is rate limited. Wait before trying again.'
  switch (result.code) {
    case 'INVALID_ARGUMENTS': return 'Check the required fields and their values.'
    case 'AUTHENTICATION_REQUIRED': return 'The protocol rejected the test identity. Reopen Studio and try again.'
    case 'ACCESS_DENIED': return 'This request falls outside the reviewed permissions. Check Security.'
    case 'OPERATION_NOT_FOUND': return 'Review the selected operation in Security.'
    case 'UPSTREAM_AUTH_FAILED': return 'Check the credentials in Connection.'
    case 'UPSTREAM_UNAVAILABLE': return 'Check the API address, network, and TLS settings.'
    case 'UPSTREAM_TIMEOUT': return 'The API took too long to respond. Check its availability and try again.'
    case 'RATE_LIMIT_EXCEEDED': return 'The test reached a rate limit. Wait before trying again.'
    case 'RESPONSE_SCHEMA_MISMATCH': return 'The API response differs from the OpenAPI schema. Review the document or choose another operation.'
    case 'RESPONSE_TOO_LARGE': return 'The response exceeds the test size limit. Try a smaller resource.'
    case 'RESPONSE_REDACTED': return 'The response was withheld because it contained protected credential data.'
    case 'MOCK_RESPONSE_UNAVAILABLE': return 'The fixture could not generate a response for this read. Choose a simpler operation.'
    case 'UNSUPPORTED_OPERATION': case 'UNSUPPORTED_PROTOCOL': return 'Choose a supported, approved operation and protocol.'
    default: return 'The protocol test could not complete. Inspect the trace before trying again.'
  }
}

const tabs = ['Response', 'HTTP Trace', 'Security'] as const

export function ResultDetails({ result, operation }: { result: ReportEvidence; operation: Operation }) {
  const id = useId()
  const buttons = useRef<(HTMLButtonElement | null)[]>([])
  const [tab, setTab] = useState(0)
  const outcome = testOutcome(result)
  const trace: [string, number | string | undefined][] = [
    ['Method', result.method], ['Path', result.resource], ['Protocol HTTP status', result.httpStatus],
    ['Upstream status', result.upstreamStatus], ['Time', result.elapsedMillis === undefined ? undefined : `${result.elapsedMillis} ms`],
    ['Correlation ID', result.correlationId],
  ]
  const observed = trace.filter((entry): entry is [string, number | string] => entry[1] !== undefined)
  return <div className="result-details">
    <div className="result-tabs" role="tablist" aria-label={`${result.protocol} test details`}>
      {tabs.map((label, index) => <button key={label} ref={element => { buttons.current[index] = element }} type="button" role="tab"
        id={`${id}-tab-${index}`} aria-selected={tab === index} aria-controls={`${id}-panel-${index}`} tabIndex={tab === index ? 0 : -1}
        onClick={() => setTab(index)} onKeyDown={event => {
          const next = event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1
            : event.key === 'ArrowRight' ? (index + 1) % tabs.length
              : event.key === 'ArrowLeft' ? (index + tabs.length - 1) % tabs.length : undefined
          if (next === undefined) return
          event.preventDefault()
          buttons.current[next]?.focus()
          setTab(next)
        }}>{label}</button>)}
    </div>
    {tabs.map((label, index) => <div key={label} className="result-panel" role="tabpanel" id={`${id}-panel-${index}`}
      aria-labelledby={`${id}-tab-${index}`} hidden={tab !== index} tabIndex={0}>
      {index === 0 && (result.body !== undefined
        ? <><JsonBlock value={result.body} /><CopyJson value={result.body} label="Copy response" /></>
        : <p>{outcome === 'FAIL' ? resultGuidance(result) : 'No response body was returned.'}</p>)}
      {index === 1 && <>
        {observed.length ? <dl className="trace">{observed.map(([term, value]) => <div key={term}><dt>{term}</dt><dd>{value}</dd></div>)}</dl>
          : <p className="muted">No HTTP exchange was recorded.</p>}
        {result.requestPreview !== undefined && <details className="section-details"><summary>Protocol request</summary><JsonBlock value={result.requestPreview} /></details>}
      </>}
      {index === 2 && <>
        {outcome === 'PASS' ? <p>The reviewed {operation.method} request passed policy and response checks.</p>
          : <p>{resultGuidance(result)}</p>}
        {result.mode === 'MOCK' && <p className="muted">Live credentials and permissions are untested.</p>}
        {(result.code || result.outcome) && <p><code>{result.code ?? result.outcome}</code></p>}
      </>}
    </div>)}
  </div>
}
