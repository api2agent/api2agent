import { useId, useState } from 'react'
import type { ReactNode } from 'react'
import { JsonBlock, Mapping, Method, Status } from './controls'
import { CopyJson, VerificationReport } from './result-details'
import type { Discovery, Mode, Operation, StudioState } from './model'

export function StudioInspection({ state, operation, agentName, busy, selectOperation, inspect, mode, editConfiguration,
  exportReady, exportReason, exportLabel, download, playground }: {
  state: StudioState; operation: Operation; agentName: string; busy: boolean; selectOperation: (id: string) => void;
  inspect: (mode: Mode) => Promise<Discovery | undefined>; mode: Mode; editConfiguration: () => void;
  exportReady: boolean; exportReason: string; exportLabel: string; download: () => void; playground: ReactNode;
}) {
  const choices = new Set(Object.values(state.reviews).flatMap(review => review.protocols))
  const views = ['Overview', 'Operations', ...(choices.has('A2A') ? ['A2A Agent Card'] : []), ...(choices.has('MCP') ? ['MCP Tools'] : []),
    'Playground', 'Security', 'Deployments', 'Verification']
  const [view, setView] = useState('Overview')
  const [search, setSearch] = useState('')
  const [result, setResult] = useState<{ operation: string; evidence: Discovery }>()
  const [details, setDetails] = useState(operation.operationId)
  const searchId = useId()
  const operationSelectId = useId()
  const inspected = result?.operation === operation.operationId ? result.evidence : undefined
  const review = state.reviews[operation.operationId]
  const filter = search.toLowerCase().trim()
  const operations = state.operations.filter(item => [item.pathTemplate, item.operationId, item.method].some(value => value.toLowerCase().includes(filter)))
  const detail = state.operations.find(item => item.operationId === details)
  async function discover() {
    const evidence = await inspect(mode)
    if (evidence) setResult({ operation: operation.operationId, evidence })
  }
  const contract = view === 'A2A Agent Card' ? inspected?.a2a : inspected?.mcp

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
        {contract !== undefined && <><JsonBlock value={contract} /><CopyJson value={contract} /></>}
        {view === 'A2A Agent Card' && inspected?.a2aCatalog !== undefined && <details className="section-details"><summary>Structured operation catalog</summary><JsonBlock value={inspected.a2aCatalog} /></details>}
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
