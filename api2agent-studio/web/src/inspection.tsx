import { useId, useState } from 'react'
import type { ReactNode } from 'react'
import { JsonBlock, Mapping, Method, Status } from './controls'
import { CopyJson, VerificationReport } from './result-details'
import type { Discovery, Json, Mode, Operation, StudioState } from './model'

export function StudioInspection({ state, operation, agentName, busy, selectOperation, inspect, mode, editConfiguration,
  exportReady, exportReason, exportLabel, download, playground, localA2aResponse }: {
  state: StudioState; operation: Operation; agentName: string; busy: boolean; selectOperation: (id: string) => void;
  inspect: (mode: Mode) => Promise<Discovery | undefined>; mode: Mode; editConfiguration: () => void;
  exportReady: boolean; exportReason: string; exportLabel: string; download: () => void; playground: ReactNode;
  localA2aResponse?: Json
}) {
  const choices = new Set(Object.values(state.reviews).flatMap(review => review.protocols))
  const views = ['Overview', 'Operations', ...(choices.has('A2A') ? ['A2A Agent Card'] : []), ...(choices.has('MCP') ? ['MCP Tools'] : []),
    'Playground', 'Security', 'Deployments', 'Verification']
  const [view, setView] = useState('Overview')
  const [search, setSearch] = useState('')
  const [result, setResult] = useState<{ operation: string; endpoint?: string; evidence: Discovery }>()
  const [details, setDetails] = useState(operation.operationId)
  const searchId = useId()
  const operationSelectId = useId()
  const endpoint = state.localAgent?.a2a
  const inspected = result?.operation === operation.operationId && result.endpoint === endpoint ? result.evidence : undefined
  const response = localA2aResponse ?? state.report.find(entry => entry.operation === operation.operationId
    && entry.protocol === 'A2A' && entry.mode === mode && entry.status === 'PASSED')?.body
  const review = state.reviews[operation.operationId]
  const filter = search.toLowerCase().trim()
  const operations = state.operations.filter(item => [item.pathTemplate, item.operationId, item.method].some(value => value.toLowerCase().includes(filter)))
  const detail = state.operations.find(item => item.operationId === details)
  async function discover() {
    const evidence = await inspect(mode)
    if (evidence) setResult({ operation: operation.operationId, endpoint, evidence })
  }

  return <div className="inspection-workspace">
    <div className="inspection-heading"><h1>{agentName}</h1><button type="button" className="button secondary" onClick={editConfiguration}>Edit configuration</button></div>
    <nav className="inspection-nav" aria-label="Studio views">{views.map(item => <button type="button" key={item}
      aria-current={view === item ? 'page' : undefined} onClick={() => setView(item)}>{item}</button>)}</nav>
    <section className="inspection-panel" aria-labelledby="inspection-title">
      <h2 id="inspection-title">{view}</h2>
      {view === 'Overview' && <dl className="trace"><div><dt>Source</dt><dd>{state.source?.title}</dd></div>
        <div><dt>Approved operations</dt><dd>{Object.keys(state.reviews).length}</dd></div><div><dt>Execution</dt><dd>Deterministic</dd></div>
        <div><dt>Protocols</dt><dd>{[...choices].join(' + ')}</dd></div></dl>}
      {view === 'Operations' && <>
        <div className="field"><label htmlFor={searchId}>Search operations</label><input id={searchId} type="search" value={search} onChange={event => setSearch(event.target.value)} /></div>
        <ul className="operation-list">{operations.slice(0, 24).map(item => <li key={item.operationId} className="operation-row">
          <button className="operation-inspect" type="button" aria-expanded={details === item.operationId} onClick={() => setDetails(item.operationId)}>
            <span className="endpoint"><Method method={item.method} /><code>{item.pathTemplate}</code></span>
            <Status tone={state.reviews[item.operationId] ? 'success' : 'neutral'}>{state.reviews[item.operationId]?.sandboxPost
              ? 'Sandbox POST approved' : state.reviews[item.operationId] ? 'Approved' : item.status === 'UNSUPPORTED' ? 'Unsupported' : 'Blocked'}</Status>
          </button>
        </li>)}</ul>
        {operations.length > 24 && <p className="muted">Narrow the search to see more results.</p>}
        {detail && <details className="section-details" open><summary>{detail.operationId}</summary><Mapping operation={detail} />
          <details className="section-details"><summary>Normalized schemas</summary><JsonBlock value={{ parameters: detail.parameters,
            ...(detail.requestBody ? { requestBody: detail.requestBody } : {}), responses: detail.responses }} /></details>
        </details>}
      </>}
      {(view === 'A2A Agent Card' || view === 'MCP Tools') && <>
        <div className="field"><label htmlFor={operationSelectId}>Approved operation</label><select id={operationSelectId} value={operation.operationId}
          onChange={event => selectOperation(event.target.value)}>{state.operations.filter(item => state.reviews[item.operationId]).map(item =>
            <option value={item.operationId} key={item.operationId}>{state.reviews[item.operationId].sandboxPost ? 'Sandbox POST' : item.method} {item.pathTemplate}</option>)}</select></div>
        <button type="button" className="button secondary" disabled={busy} onClick={() => { void discover() }}>Inspect protocols</button>
        {view === 'A2A Agent Card' && inspected?.a2a !== undefined && <AgentCardView value={inspected.a2a} />}
        {view === 'A2A Agent Card' && inspected?.a2aCatalog !== undefined && <OperationCatalogView value={inspected.a2aCatalog} />}
        {view === 'A2A Agent Card' && response !== undefined && <section className="agent-card-view">
          <h3>Latest A2A response</h3><JsonBlock value={response} />
        </section>}
        {view === 'MCP Tools' && inspected?.mcp !== undefined && <><JsonBlock value={inspected.mcp} /><CopyJson value={inspected.mcp} /></>}
      </>}
      {view === 'Playground' && playground}
      {view === 'Security' && <dl className="trace"><div><dt>Policy</dt><dd>Deny by default</dd></div>
        <div><dt>Local test resource</dt><dd>{review.resourcePath}</dd></div><div><dt>Response fields</dt><dd>{review.outputPointers.join(', ') || 'None'}</dd></div></dl>}
      {view === 'Deployments' && <><button className="button secondary" type="button" disabled={busy || !exportReady} onClick={download}>{exportLabel}</button>
        {!exportReady && <p className="muted">{exportReason}</p>}
        {exportReady && mode === 'MOCK' && <p className="muted">Verified with synthetic responses only.</p>}</>}
      {view === 'Verification' && <VerificationReport state={state} />}
    </section>
  </div>
}

type JsonObject = { [key: string]: Json }

function jsonObject(value: Json | undefined): JsonObject | undefined {
  return value !== undefined && value !== null && typeof value === 'object' && !Array.isArray(value) ? value : undefined
}

function jsonObjects(value: Json | undefined): JsonObject[] {
  return Array.isArray(value) ? value.map(jsonObject).filter(item => item !== undefined) : []
}

function text(value: Json | undefined): string | undefined {
  return typeof value === 'string' ? value : undefined
}

function AgentCardView({ value }: { value: Json }) {
  const title = useId()
  const card = jsonObject(value)
  const interfaces = jsonObjects(card?.supportedInterfaces)
  const extensions = jsonObjects(jsonObject(card?.capabilities)?.extensions)
  const skills = jsonObjects(card?.skills)
  const auth = Object.values(jsonObject(card?.securitySchemes) ?? {}).flatMap(item => {
    const scheme = jsonObject(jsonObject(item)?.httpAuthSecurityScheme)
    const name = text(scheme?.scheme)
    const format = text(scheme?.bearerFormat)
    return name ? [[name, format].filter(Boolean).join(' ')] : []
  })
  return <section className="agent-card-view" aria-labelledby={title}>
    <h3 id={title}>{text(card?.name) ?? 'Agent Card'}</h3>
    {text(card?.description) && <p>{text(card?.description)}</p>}
    <dl className="trace">
      {text(card?.version) && <div><dt>Card version</dt><dd>{text(card?.version)}</dd></div>}
      {interfaces.map((binding, index) => <div key={index}><dt>Interface</dt>
        <dd>{[text(binding.protocolBinding), text(binding.protocolVersion)].filter(Boolean).join(' ')}<br /><code>{text(binding.url)}</code></dd></div>)}
      {auth.length > 0 && <div><dt>Caller authentication</dt><dd>{auth.join(', ')}</dd></div>}
    </dl>
    {skills.length > 0 && <div><h4>Skills</h4><ul className="contract-list">
      {skills.map((skill, index) => <li key={index}><strong>{text(skill.name) || text(skill.id)}</strong>
        {text(skill.description) && <p>{text(skill.description)}</p>}</li>)}</ul></div>}
    {extensions.length > 0 && <div><h4>Extensions</h4><ul className="contract-list">{extensions.map((extension, index) =>
      <li key={index}>{text(extension.description) && <p>{text(extension.description)}</p>}
        <code>{text(extension.uri)}</code>{extension.required === true && <small className="extension-required">Required</small>}
        {text(jsonObject(extension.params)?.catalogUrl) && <dl className="trace">
          <div><dt>Catalog URL</dt><dd><code>{text(jsonObject(extension.params)?.catalogUrl)}</code></dd></div></dl>}
      </li>)}</ul></div>}
    <ContractJson label="Agent Card JSON" value={value} />
  </section>
}

function OperationCatalogView({ value }: { value: Json }) {
  const title = useId()
  const operations = jsonObjects(jsonObject(value)?.operations)
  return <section className="operation-catalog-view" aria-labelledby={title}>
    <h3 id={title}>Authenticated operation catalog</h3>
    {operations.length ? <ul className="contract-list catalog-operations">{operations.map((operation, index) =>
      <li key={text(operation.operationId) ?? index}>
        <h4><code>{text(operation.operationId)}</code></h4>
        {text(operation.description) && <p>{text(operation.description)}</p>}
        {operation.inputSchema !== undefined && <details className="section-details">
          <summary>Input schema</summary><JsonBlock value={operation.inputSchema} />
        </details>}
        {operation.outputSchema !== undefined && <details className="section-details">
          <summary>Projected output schema</summary><JsonBlock value={operation.outputSchema} />
        </details>}
      </li>)}</ul> : <p className="muted">The catalog returned no operations for this caller.</p>}
    <ContractJson label="Operation catalog JSON" value={value} />
  </section>
}

function ContractJson({ label, value }: { label: string; value: Json }) {
  return <details className="section-details"><summary>{label}</summary><JsonBlock value={value} />
    <CopyJson label="Copy JSON" value={value} /></details>
}
