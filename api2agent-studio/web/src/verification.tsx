import { useId, useState } from 'react'
import { ErrorNotice, Mapping, Method, TypedFields } from './controls'
import { buildArguments, pathArguments } from './model'
import { ProtocolContracts, OutcomeLabel, ResultDetails, VerificationReport, resultGuidance } from './result-details'
import { StudioIcon } from './studio-icons'
import type { Arguments, Discovery, FieldValues, Mode, Operation, Protocol, ReportEntry, Review, StudioState } from './model'

export interface VerificationProps {
  state: StudioState
  operation: Operation
  review: Review
  busy: boolean
  mode: Mode
  agentName: string
  selectOperation: (id: string) => void
  inspect: (mode: Mode) => Promise<Discovery | undefined>
  verify: (protocol: Protocol, mode: Mode, confirmedLive: boolean, args: Arguments) => Promise<ReportEntry | undefined>
  previous: () => void
  openStudio?: () => void
  download: () => void
  downloadReview?: () => void
  exportReady: boolean
  exportReason: string
  invalidateEvidence: (clearPreviousTest?: boolean) => void
}

export function Verification({ state, operation, review, busy, mode, agentName, selectOperation, inspect, verify, previous,
  openStudio, download, downloadReview, exportReady, exportReason, invalidateEvidence }: VerificationProps) {
  const opId = useId()
  const protocolId = useId()
  const initial = review.protocols
  const [protocol, setProtocol] = useState<Protocol | 'BOTH'>(initial.length === 2 ? 'BOTH' : initial[0])
  const [values, setValues] = useState<FieldValues>(() => pathArguments(operation, review.serverUrl, review.resourcePath))
  const [confirmed, setConfirmed] = useState(false)
  const [localError, setLocalError] = useState('')
  const [working, setWorking] = useState(false)
  const [discovery, setDiscovery] = useState<Discovery>()
  const chosen = protocol === 'BOTH' ? initial : [protocol]
  const entries = chosen.map(value => state.report.find(entry => entry.operation === operation.operationId && entry.mode === mode && entry.protocol === value))
  const complete = entries.every(entry => entry?.status === 'PASSED')
  const failed = entries.some(entry => entry?.status === 'FAILED')
  const reviewedOperations = state.operations.filter(item => Object.hasOwn(state.reviews, item.operationId))
  const missing = mode === 'LIVE' && review.credentials.some(scheme => !state.credentialStatus?.[operation.operationId]?.[scheme])
  const reason = missing ? 'Configure this operation’s credentials in Connection.'
    : mode === 'LIVE' && !confirmed ? 'Confirm the Live request.' : ''

  async function runTest() {
    if (working || busy || reason) return
    setLocalError('')
    let args: Arguments
    try {
      args = buildArguments(operation, values, review.argumentProfile)
    } catch (error) {
      setLocalError((error as Error).message)
      return
    }
    setWorking(true)
    invalidateEvidence(true)
    try {
      const contracts = await inspect(mode)
      if (!contracts) return
      setDiscovery(contracts)
      for (const selected of chosen) {
        if (!await verify(selected, mode, confirmed, args)) return
      }
    } finally {
      setConfirmed(false)
      setWorking(false)
    }
  }

  return <div className="verification">
    <div className="test-agent"><span className="source-symbol"><StudioIcon name="activity" /></span><div>
      <strong>{agentName}</strong><small>{initial.join(' + ')} · {reviewedOperations.length} approved {reviewedOperations.length === 1 ? 'read' : 'reads'}</small>
    </div></div>
    <form className="wizard-form test-form" onSubmit={event => { event.preventDefault(); void runTest() }}>
      <fieldset className="plain-fieldset wizard-fields" disabled={working || busy}>
        <div className="test-selectors">
          <div className="field"><label htmlFor={opId}>Operation</label><select id={opId} value={operation.operationId}
            onChange={event => selectOperation(event.target.value)}>{reviewedOperations.map(item => <option key={item.operationId} value={item.operationId}>
              {item.method} {item.pathTemplate}</option>)}</select></div>
          <div className="field"><label htmlFor={protocolId}>Protocol</label><select id={protocolId} value={protocol}
            onChange={event => setProtocol(event.target.value as typeof protocol)}>
            {initial.length === 2 && <option value="BOTH">Both</option>}{initial.map(item => <option key={item}>{item}</option>)}
          </select></div>
        </div>
        {operation.parameters.some(parameter => parameter.location === 'path') && <TypedFields
          parameters={operation.parameters.filter(parameter => parameter.location === 'path')} values={values}
          onChange={next => { setValues(next); setConfirmed(false); invalidateEvidence() }} />}
        {mode === 'MOCK' && operation.parameters.some(parameter => parameter.location === 'path') && <small className="muted">Sample values are synthetic.</small>}
        <details className="section-details"><summary>Request details</summary>
          <div className="endpoint"><Method method={operation.method} /><code>{review.resourcePath}</code></div>
          <Mapping operation={operation} />
          {discovery && <ProtocolContracts discovery={discovery} />}
        </details>
        {mode === 'LIVE' && <label className="check notice notice-warning"><input type="checkbox" checked={confirmed}
          onChange={event => setConfirmed(event.target.checked)} />Run {operation.method} {review.resourcePath} on {new URL(review.serverUrl).host}</label>}
        <ErrorNotice message={localError} />
      </fieldset>
      <div className="wizard-footer">
        {reason && <p className="wizard-next-reason muted" role="status">{reason}</p>}
        <div className="wizard-actions step-actions"><button type="button" className="button secondary" disabled={working || busy} onClick={previous}>Back</button>
          <button className="button primary" disabled={working || busy || !!reason}><StudioIcon name="play" />{working ? 'Running…' : 'Run test'}</button></div>
      </div>
    </form>
    {(complete || failed || entries.some(entry => entry && entry.status !== 'UNTESTED')) && <section className="test-results" aria-labelledby="result-title">
      <h2 id="result-title" role="status">{complete ? 'Test passed' : failed ? 'Test failed' : 'Test results'}</h2>
      <ul className="test-outcomes">{entries.map((entry, index) => <li className="test-outcome" key={chosen[index]}>
        <strong>{chosen[index]}</strong><OutcomeLabel entry={entry} />
        {entry?.elapsedMillis !== undefined && <span>{entry.elapsedMillis} ms</span>}
      </li>)}</ul>
      {failed && <p className="notice notice-error" role="alert">{resultGuidance(entries.find(entry => entry?.status === 'FAILED')!)}</p>}
      {entries.map(entry => entry && entry.status !== 'UNTESTED' && <details className="section-details" key={entry.protocol}>
        <summary>{entry.protocol} result</summary><ResultDetails result={entry} operation={operation} />
      </details>)}
      <details className="section-details"><summary>Verification details</summary><VerificationReport state={state} /></details>
      {complete && <div className="completion"><div className="wizard-inline-actions">
        {openStudio && <button type="button" className="button secondary" onClick={openStudio}>Open Studio</button>}
        <button type="button" className="button secondary" disabled={!exportReady} onClick={download}><StudioIcon name="download" />Export deployment</button>
        {downloadReview && <button type="button" className="button quiet" onClick={downloadReview}>Download review</button>}
      </div>{!exportReady && <p className="muted">{exportReason}</p>}</div>}
    </section>}
  </div>
}
