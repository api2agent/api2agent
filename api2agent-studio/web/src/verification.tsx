import { useId, useRef, useState } from 'react'
import { ErrorNotice, JsonBlock, Mapping, Method, TypedFields } from './controls'
import { LocalAgentPanel } from './local-agent'
import type { LocalAgentActions } from './local-agent'
import { buildArguments, pathArguments, sandboxBodyLimit, sandboxPostAvailable, verificationPayload, verificationProtocols } from './model'
import { ProtocolContracts, OutcomeLabel, ResultDetails, VerificationReport, resultGuidance } from './result-details'
import { StudioIcon } from './studio-icons'
import type { Discovery, FieldValues, Mode, Operation, Protocol, ReportEntry, Review, StudioState, VerificationInput } from './model'

export interface VerificationProps {
  state: StudioState
  operation: Operation
  review: Review
  busy: boolean
  mode: Mode
  agentName: string
  selectOperation: (id: string) => void
  inspect: (mode: Mode) => Promise<Discovery | undefined>
  verify: (request: VerificationInput) => Promise<ReportEntry | undefined>
  previous: () => void
  openStudio?: () => void
  download: () => void
  downloadReview?: () => void
  exportReady: boolean
  exportReason: string
  exportLabel: string
  invalidateEvidence: (retryProtocols?: Protocol[]) => void
  local?: LocalAgentActions
}

export function Verification({ state, operation, review, busy, mode, agentName, selectOperation, inspect, verify, previous,
  openStudio, download, downloadReview, exportReady, exportReason, exportLabel, invalidateEvidence, local }: VerificationProps) {
  const opId = useId()
  const protocolId = useId()
  const bodyId = useId()
  const initial = review.protocols
  const post = operation.method === 'POST'
  const [protocol, setProtocol] = useState<Protocol | 'BOTH'>(!post && initial.length === 2 ? 'BOTH' : initial[0])
  const [values, setValues] = useState<FieldValues>(() => pathArguments(operation, review.serverUrl, review.resourcePath))
  const [body, setBody] = useState('')
  const [confirmed, setConfirmed] = useState(false)
  const [localError, setLocalError] = useState('')
  const [working, setWorking] = useState(false)
  const running = useRef(false)
  const [discovery, setDiscovery] = useState<Discovery>()
  const chosen = verificationProtocols(initial, protocol, post)
  const entries = chosen.map(value => state.report.find(entry => entry.operation === operation.operationId && entry.mode === mode && entry.protocol === value))
  const complete = entries.length > 0 && entries.every(entry => entry?.status === 'PASSED')
  const failed = entries.some(entry => entry?.status === 'FAILED')
  const reviewedOperations = state.operations.filter(item => Object.hasOwn(state.reviews, item.operationId))
  const missing = mode === 'LIVE' && review.credentials.some(scheme => !state.credentialStatus?.[operation.operationId]?.[scheme])
  const reason = post && (!review.sandboxPost || mode !== 'LIVE' || !sandboxPostAvailable(operation, state.wizard, state.demo))
    ? 'Approve this sandbox POST in Security before running it.'
    : missing ? 'Configure this operation’s credentials in Connection.'
      : !chosen.length ? 'Choose a protocol.'
        : mode === 'LIVE' && !confirmed ? post ? 'Confirm this single sandbox POST.' : 'Confirm the Live request.' : ''

  async function runTest() {
    if (running.current || busy || reason) return
    setLocalError('')
    if (post) setConfirmed(false)
    let requests: VerificationInput[]
    try {
      const args = buildArguments(operation, values, review.argumentProfile)
      const confirmationId = post ? crypto.randomUUID() : undefined
      requests = chosen.map(selected => verificationPayload(operation, selected, mode, confirmed, args, confirmationId, body))
    } catch (error) {
      setLocalError((error as Error).message)
      return
    }
    running.current = true
    setWorking(true)
    invalidateEvidence(chosen)
    try {
      if (!post) {
        const contracts = await inspect(mode)
        if (!contracts) return
        setDiscovery(contracts)
      }
      for (const request of requests) {
        if (!await verify(request)) return
      }
    } finally {
      setConfirmed(false)
      setWorking(false)
      running.current = false
    }
  }

  return <div className="verification">
    <div className="test-agent"><span className="source-symbol"><StudioIcon name="activity" /></span><div>
      <strong>{agentName}</strong><small>{initial.join(' + ')} · {reviewedOperations.length} approved {reviewedOperations.length === 1 ? 'operation' : 'operations'}</small>
    </div></div>
    {local && <LocalAgentPanel local={local} busy={busy || working} path={review.resourcePath}
      argumentsFor={() => buildArguments(operation, values, review.argumentProfile)} />}
    <form className="wizard-form test-form" onSubmit={event => { event.preventDefault(); void runTest() }}>
      <fieldset className="plain-fieldset wizard-fields" disabled={working || busy}>
        <div className="test-selectors">
          <div className="field"><label htmlFor={opId}>Operation</label><select id={opId} value={operation.operationId}
            onChange={event => selectOperation(event.target.value)}>{reviewedOperations.map(item => <option key={item.operationId} value={item.operationId}>
              {state.reviews[item.operationId].sandboxPost ? 'Sandbox POST' : item.method} {item.pathTemplate}</option>)}</select></div>
          <div className="field"><label htmlFor={protocolId}>Protocol</label><select id={protocolId} value={protocol}
            onChange={event => { setProtocol(event.target.value as typeof protocol); if (post) setConfirmed(false) }}>
            {!post && initial.length === 2 && <option value="BOTH">Both</option>}{initial.map(item => <option key={item}>{item}</option>)}
          </select></div>
        </div>
        {!post && operation.parameters.some(parameter => parameter.location === 'path') && <TypedFields
          parameters={operation.parameters.filter(parameter => parameter.location === 'path')} values={values}
          onChange={next => { setValues(next); setConfirmed(false); invalidateEvidence() }} />}
        {mode === 'MOCK' && operation.parameters.some(parameter => parameter.location === 'path') && <small className="muted">Sample values are synthetic.</small>}
        {post && operation.requestBody && <div className="field">
          <label htmlFor={bodyId}>JSON request body {operation.requestBody.required ? '(required)' : '(optional)'}</label>
          <textarea id={bodyId} rows={5} maxLength={sandboxBodyLimit} value={body} autoComplete="off" spellCheck={false}
            aria-describedby={`${bodyId}-hint`} onChange={event => {
              setBody(event.target.value); setConfirmed(false); setLocalError(''); invalidateEvidence()
            }} />
          <small id={`${bodyId}-hint`}>{operation.requestBody.required ? 'Enter a JSON value.'
            : 'Leave blank to omit the body. Enter null to send JSON null.'} The JSON request body must fit within 64 KiB.</small>
        </div>}
        <details className="section-details"><summary>Request details</summary>
          <div className="endpoint"><Method method={operation.method} /><code>{review.resourcePath}</code></div>
          <Mapping operation={operation} />
          {post && operation.requestBody && <details className="section-details"><summary>Request body schema</summary>
            <JsonBlock value={JSON.parse(operation.requestBody.schema.json)} />
          </details>}
          {discovery && <ProtocolContracts discovery={discovery} />}
        </details>
        {mode === 'LIVE' && <label className="check notice notice-warning"><input type="checkbox" checked={confirmed}
          onChange={event => setConfirmed(event.target.checked)} />
          {post ? <span>Send one {protocol} POST to <code>{review.resourcePath}</code> on {new URL(review.serverUrl).host}. This can change sandbox data.</span>
            : <>Run {operation.method} {review.resourcePath} on {new URL(review.serverUrl).host}</>}
        </label>}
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
    </section>}
    <div className="completion"><div className="wizard-inline-actions">
      {(complete || local?.addresses) && openStudio && <button type="button" className="button secondary" onClick={openStudio}>Open Studio</button>}
      <button type="button" className="button secondary" disabled={!exportReady || busy || working} onClick={download}>
        <StudioIcon name="download" />{exportLabel}</button>
      {complete && downloadReview && <button type="button" className="button quiet" onClick={downloadReview}>Download review</button>}
    </div>{!exportReady && <p className="muted">{exportReason}</p>}
      {exportReady && mode === 'MOCK' && <p className="muted">Verified with synthetic responses only.</p>}</div>
  </div>
}
