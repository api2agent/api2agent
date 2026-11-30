import { useState } from 'react'
import { Mapping, Method, Status, TypedFields } from './controls'
import { knownPeers, protocols, reviewable, suggestResourcePath } from './model'
import type { Operation, Protocol, Review, ReviewDraft, StudioState } from './model'

const fileLimit = 64 * 1024

interface SetupProps {
  operation: Operation
  draft: ReviewDraft
  change: (draft: Partial<ReviewDraft>) => void
}

export function ImportSource({ state, selected, busy, selectOperation, loadDemo, importSource }: {
  state: StudioState
  selected: string
  busy: boolean
  selectOperation: (id: string) => void
  loadDemo: () => void
  importSource: (file: File) => void
}) {
  const [file, setFile] = useState<File>()
  const tooLarge = file !== undefined && file.size > fileLimit
  return <>
    <div className="source-options">
      <form className="source-option" onSubmit={event => {
        event.preventDefault()
        if (file && !tooLarge) importSource(file)
      }}>
        <h3>OpenAPI document</h3>
        <p>Choose an OpenAPI 3.0 or 3.1 document in YAML or JSON.</p>
        <label className="file-label" htmlFor="source-file">Source file</label>
        <input id="source-file" type="file" accept=".json,.yaml,.yml,application/json,application/yaml" required
          onChange={event => setFile(event.target.files?.[0])} disabled={busy} aria-describedby={tooLarge ? 'file-size' : undefined} />
        {tooLarge && <small id="file-size" role="alert">Choose a document no larger than 64 KiB.</small>}
        <button className="button secondary" disabled={!file || tooLarge || busy}>{state.operations.length ? 'Replace source' : 'Import document'}</button>
      </form>
      <section className="source-option demo-option" aria-labelledby="demo-heading">
        <div className="demo-heading"><h3 id="demo-heading">Demo catalog</h3><Status tone="accent">Mock fixture</Status></div>
        <p>Use the synthetic product API to try the complete verification workflow.</p>
        <button type="button" className="button primary" onClick={loadDemo} disabled={busy}>{state.demo ? 'Reload demo fixture' : 'Load demo fixture'}</button>
      </section>
    </div>
    {state.operations.length > 0 && <p className="muted source-replacement">Importing another source clears the current reviews and reports.</p>}
    <section aria-labelledby="catalog-heading" className="section-block">
      <div className="section-heading"><h3 id="catalog-heading">Operation catalog</h3><span className="count">{state.operations.length}</span></div>
      {state.operations.length ? <div className="table-scroll" tabIndex={0}>
        <table className="catalog-table">
          <caption className="sr-only">Imported REST operations</caption>
          <thead><tr><th scope="col">Select</th><th scope="col">REST endpoint</th><th scope="col">Operation ID</th><th scope="col">Status</th></tr></thead>
          <tbody>{state.operations.map(operation => {
            const ready = reviewable(operation)
            const reviewed = Object.hasOwn(state.reviews, operation.operationId)
            return <tr key={operation.operationId} className={selected === operation.operationId ? 'selected-row' : undefined}>
              <td><input type="radio" name="operation" aria-label={`Select ${operation.operationId}`} checked={selected === operation.operationId}
                onChange={() => selectOperation(operation.operationId)} disabled={busy} /></td>
              <td><span className="endpoint"><Method method={operation.method} /><code>{operation.pathTemplate}</code></span></td>
              <td><code>{operation.operationId}</code></td>
              <td>{reviewed ? <Status tone="success">Reviewed</Status> : ready
                ? <Status tone={operation.status === 'SUPPORTED' ? 'neutral' : 'warning'}>{operation.status === 'SUPPORTED' ? 'Available' : 'Setup needed'}</Status>
                : <Status tone="danger">Blocked</Status>}</td>
            </tr>
          })}</tbody>
        </table>
      </div> : <div className="empty-state">Import a document or load the demo to list its operations.</div>}
    </section>
  </>
}

function nextStep(buttonLabel: string, busy: boolean, previous: () => void, allowNext = true) {
  return <div className="step-actions">
    <button type="button" className="button secondary" onClick={previous} disabled={busy}>Back</button>
    <button className="button primary" disabled={busy || !allowNext}>{buttonLabel}</button>
  </div>
}

interface StepFormProps extends SetupProps {
  busy: boolean
  next: () => void
  previous: () => void
}

export function Connection({ operation, draft, change, busy, next, previous }: StepFormProps) {
  function chooseServer(serverUrl: string) {
    change({ serverUrl, resourcePath: '', liveAllowed: false, peers: knownPeers(operation, serverUrl).join('\n') })
  }

  const alternatives = operation.security.alternatives
  const selected = draft.securityAlternative !== '' ? alternatives[Number(draft.securityAlternative)] : undefined
  const noAuth = alternatives.length === 0 || selected !== undefined && Object.keys(selected).length === 0
  const nonHeaderKeys = Object.keys(selected ?? {}).some(name => {
    const scheme = operation.security.schemes[name]
    return scheme?.type === 'apiKey' && scheme.location !== 'header'
  })
  return <form onSubmit={event => {
    event.preventDefault()
    if (!draft.resourcePath) change({ resourcePath: suggestResourcePath(operation, draft.serverUrl) })
    next()
  }}>
    <fieldset className="plain-fieldset" disabled={busy}>
      <div className="field">
        <label htmlFor="server-url">Upstream base URL</label>
        {operation.serverOptions.length > 1 ? <select id="server-url" required value={draft.serverUrl} onChange={event => chooseServer(event.target.value)}>
          <option value="" disabled>Choose an advertised server</option>
          {operation.serverOptions.map(url => <option key={url} value={url}>{url}</option>)}
        </select> : <input id="server-url" type="url" required pattern="https://.+" placeholder="https://sandbox.example.com/v1" value={draft.serverUrl}
          onChange={event => chooseServer(event.target.value)} readOnly={operation.serverOptions.length === 1} autoComplete="off" spellCheck={false} />}
        <small>{operation.serverOptions.length ? 'From the imported OpenAPI document.' : 'Enter a concrete HTTPS URL without credentials, a query, or a fragment.'}</small>
      </div>
      <div className="field">
        <label htmlFor="auth-alternative">Upstream authentication</label>
        {alternatives.length ? <select id="auth-alternative" required value={draft.securityAlternative}
          onChange={event => change({ securityAlternative: event.target.value, confirmedNoAuthentication: false, allowNonHeaderApiKeys: false })}>
          <option value="" disabled>Choose an authentication alternative</option>
          {alternatives.map((choice, index) => <option key={index} value={index}>{Object.keys(choice).join(' + ') || 'No authentication'}</option>)}
        </select> : <input id="auth-alternative" readOnly value="No authentication documented" />}
      </div>
      {noAuth && <label className="check notice notice-warning"><input type="checkbox" required checked={draft.confirmedNoAuthentication}
        onChange={event => change({ confirmedNoAuthentication: event.target.checked })} />I confirm this operation can be called without upstream authentication.</label>}
      {selected && Object.entries(selected).map(([scheme, scopes]) => <div className="scheme-detail" key={scheme}>
        <code>{scheme}</code><span>{operation.security.schemes[scheme]?.type}
          {operation.security.schemes[scheme]?.location ? ` in ${operation.security.schemes[scheme].location}` : ''}
          {scopes.length ? ` · ${scopes.join(', ')}` : ''}</span>
      </div>)}
      {nonHeaderKeys && <label className="check notice notice-warning"><input type="checkbox" required
        checked={draft.allowNonHeaderApiKeys} onChange={event => change({ allowNonHeaderApiKeys: event.target.checked })} />
        I approve sending API keys in the documented query or cookie. The upstream may log these values.</label>}
    </fieldset>
    {nextStep('Continue to protocols', busy, previous)}
  </form>
}

export function Protocols({ operation, draft, change, busy, next, previous }: StepFormProps) {
  const details: Record<Protocol, { name: string; description: string; endpoint: string }> = {
    MCP: { name: 'Model Context Protocol', description: 'Expose a typed tool that clients can discover and call.', endpoint: '/mcp' },
    A2A: { name: 'Agent2Agent', description: 'Advertise a structured operation in an Agent Card and operation catalog.', endpoint: '/a2a' },
  }
  return <form onSubmit={event => { event.preventDefault(); next() }}>
    <fieldset className="plain-fieldset" disabled={busy}>
      <legend className="form-legend">Deterministic agent mode</legend>
      <p className="muted mode-intro">The runtime maps typed protocol arguments directly to the reviewed REST operation.</p>
      <div className="protocol-options">
        {protocols.map(protocol => {
          const detail = details[protocol]
          return <label className="protocol-option" key={protocol}>
            <input type="checkbox" checked={draft.protocols.includes(protocol)} onChange={event => change({
              protocols: protocols.filter(option => option === protocol ? event.target.checked : draft.protocols.includes(option)),
            })} />
            <span><strong>{detail.name}</strong><small>{detail.description}</small></span><code>{detail.endpoint}</code>
          </label>
        })}
      </div>
      <div className="field">
        <label htmlFor="resource-path">Approved resource path</label>
        <input id="resource-path" placeholder="/products/p-1" value={draft.resourcePath} onChange={event => change({ resourcePath: event.target.value })}
          required autoComplete="off" spellCheck={false} />
        <small>Use the concrete upstream path, including any base URL prefix and resource IDs. The imported template is <code>{operation.pathTemplate}</code>.</small>
      </div>
    </fieldset>
    {nextStep('Continue to permissions', busy, previous, draft.protocols.length > 0)}
  </form>
}

export function Permissions({ operation, draft, change, busy, next, previous, approved, demo }: StepFormProps & { approved: boolean; demo: boolean }) {
  const parameters = operation.parameters.filter(parameter => parameter.location !== 'path')
  const provisioned = !demo && knownPeers(operation, draft.serverUrl).length > 0
  return <form onSubmit={event => { event.preventDefault(); next() }}>
    <fieldset className="plain-fieldset" disabled={busy}>
      <div className="field">
        <label htmlFor="output-pointers">Allowed response fields</label>
        <textarea id="output-pointers" rows={3} placeholder="/id" value={draft.outputPointers}
          onChange={event => change({ outputPointers: event.target.value })} autoComplete="off" spellCheck={false} />
        <small>Enter one JSON Pointer per line. Leave blank to suppress the response body. Enter <code>""</code> to allow all declared fields.</small>
      </div>
      {parameters.length > 0 && <details className="section-details" open={parameters.some(parameter => parameter.required)}>
        <summary>Fixed request arguments</summary>
        <p className="muted">Approve the exact query, header, and cookie values that every invocation must include.</p>
        <TypedFields fixed parameters={parameters} values={draft.argumentProfile} onChange={argumentProfile => change({ argumentProfile })} />
      </details>}
      <label className="check notice notice-warning"><input type="checkbox" checked={draft.liveAllowed} disabled={!provisioned}
        onChange={event => change({ liveAllowed: event.target.checked })} />Allow this operation to send a live read to the approved upstream.</label>
      {!provisioned && <p className="muted mode-help">{demo ? 'The demo fixture supports Mock verification.' : 'Provision this HTTPS sandbox in the local runtime to enable Live verification.'}</p>}
      {draft.liveAllowed && <div className="field">
        <label htmlFor="permitted-peers">Approved peer IP addresses</label>
        <textarea id="permitted-peers" rows={2} value={draft.peers} onChange={event => change({ peers: event.target.value })}
          required autoComplete="off" spellCheck={false} />
        <small>Enter literal IP addresses, one per line. Review the destination before authorizing a live call.</small>
      </div>}
    </fieldset>
    {nextStep(approved ? 'Save review and verify' : 'Approve operation', busy, previous)}
  </form>
}

export function OperationSummary({ operation, review, draft, demo }: { operation?: Operation; review?: Review; draft?: ReviewDraft; demo: boolean }) {
  return <aside className="review-rail" aria-label="Operation review">
    <div className="rail-heading"><h2>Operation review</h2>{demo && <Status tone="accent">Demo</Status>}</div>
    {operation && draft ? <>
      <div className="rail-endpoint"><Method method={operation.method} /><code>{operation.pathTemplate}</code></div>
      <p className="rail-id"><code>{operation.operationId}</code></p>
      <dl className="review-facts">
        <div><dt>Exposure</dt><dd>{review ? <Status tone="success">Reviewed</Status> : <Status tone="warning">Blocked until approved</Status>}</dd></div>
        <div><dt>Upstream</dt><dd><code>{draft.serverUrl || 'Select a server'}</code></dd></div>
        <div><dt>Protocols</dt><dd>{draft.protocols.length ? <span className="status-list">{draft.protocols.map(protocol => <Status key={protocol}>{protocol}</Status>)}</span> : 'None selected'}</dd></div>
        <div><dt>Live access</dt><dd>{review?.liveAllowed ? <Status tone="warning">Reviewed live read</Status> : 'Disabled'}</dd></div>
      </dl>
      {operation.diagnostics.length > 0 && <div className="rail-notes">
        <h3>Import diagnostics</h3>
        <ul>{operation.diagnostics.map(diagnostic => <li key={`${diagnostic.code}:${diagnostic.message}`}>{diagnostic.message}</li>)}</ul>
      </div>}
      {!reviewable(operation) && <p className="notice notice-warning">Studio supports reviewed GET and HEAD operations. This operation will stay blocked.</p>}
      <details className="section-details rail-mapping"><summary>REST request mapping</summary><Mapping operation={operation} /></details>
    </> : <p className="muted">Select an operation to see its endpoint and review status.</p>}
  </aside>
}

export function StageHeader({ title, description }: { title: string; description: string }) {
  return <div className="stage-header"><h2 id="stage-title" tabIndex={-1}>{title}</h2><p>{description}</p></div>
}
