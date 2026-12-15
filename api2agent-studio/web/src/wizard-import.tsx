import { useId, useState } from 'react'
import { downloadExample, downloadExamples, studioRequest } from './api'
import { ErrorNotice, Method } from './controls'
import { reviewable, sandboxPostCandidate } from './model'
import type { StudioState } from './model'
import { StudioIcon } from './studio-icons'
import { StepFooter } from './wizard-fields'
import type { SourceSummary } from './wizard-fields'
import { additionalLanguages, primaryLanguages } from './quick-code'
import type { QuickConversion } from './quick-code'

const fileLimit = 64 * 1024
const fileKinds = /\.(json|ya?ml)$/i

export interface ImportStepProps {
  state: StudioState
  busy: boolean
  error?: string
  source?: SourceSummary
  approvedSources?: string[]
  importFile: (file: File) => void
  importUrl: (url: string) => void
  loadDemo: () => void
  next: () => void
  confirmReplace?: () => boolean
}

export function ImportStep({ state, busy, error = '', source, approvedSources, importFile, importUrl, loadDemo,
  next, confirmReplace }: ImportStepProps) {
  const fileInput = useId()
  const urlInput = useId()
  const importHelp = useId()
  const [file, setFile] = useState<File>()
  const [url, setUrl] = useState('')
  const [replacing, setReplacing] = useState(false)
  const [dragging, setDragging] = useState(false)
  const [localError, setLocalError] = useState('')
  const [originalSource, setOriginalSource] = useState<SourceSummary>()
  const loaded = source !== undefined || state.operations.length > 0
  const choosing = !loaded || replacing && originalSource === source
  const candidate = state.operations.some(operation => reviewable(operation) || !state.demo && sandboxPostCandidate(operation))
  const address = url.trim()
  const invalidAddress = address.length > 0 && !/^https?:\/\/[^\s]+$/i.test(address)
  const canImport = !!file || !!address && !invalidAddress

  function chooseFile(selected?: File) {
    if (!selected) return
    setUrl('')
    if (!fileKinds.test(selected.name) || selected.size < 1 || selected.size > fileLimit) {
      setFile(undefined)
      setLocalError('Choose a JSON or YAML file up to 64 KB.')
      return
    }
    setFile(selected)
    setLocalError('')
  }

  function replace() {
    setOriginalSource(source)
    setReplacing(true)
    setFile(undefined)
    setUrl('')
    setLocalError('')
  }

  function confirm() {
    return !loaded || (confirmReplace?.() ?? window.confirm('Replace the API and clear its settings?'))
  }

  if (!choosing) {
    return <form className="wizard-form" onSubmit={event => { event.preventDefault(); if (candidate) next() }}>
      <SourceResult state={state} source={source} />
      {!!source?.examples?.mappings.length &&
        <SourceExamples key={source.sha256 + source.label} csrf={state.csrf} mappings={source.examples.mappings} busy={busy} />}
      <div className="wizard-inline-actions"><button className="button secondary" type="button" onClick={replace} disabled={busy}>Replace source</button></div>
      <StepFooter busy={busy} reason={!candidate ? 'Choose a source with a read operation or a provisioned sandbox POST.' : undefined} />
    </form>
  }

  return <form className="wizard-form" onSubmit={event => {
    event.preventDefault()
    if (busy || !canImport || !confirm()) return
    if (file) importFile(file)
    else importUrl(address)
  }}>
    <fieldset className="plain-fieldset wizard-fields" disabled={busy}>
      <div className={`source-drop${dragging ? ' is-dragging' : ''}`}
        onDragOver={event => { event.preventDefault(); if (!busy) setDragging(true) }}
        onDragLeave={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setDragging(false) }}
        onDrop={event => {
          event.preventDefault()
          setDragging(false)
          if (busy) return
          if (event.dataTransfer.files.length === 1) chooseFile(event.dataTransfer.files[0])
          else setLocalError('Drop one OpenAPI file at a time.')
        }}>
        <span className="source-symbol"><StudioIcon name={file ? 'file' : 'upload'} /></span>
        <div><strong>{file?.name ?? 'Drop your OpenAPI file here'}</strong><small>{file ? 'Ready to import' : 'JSON or YAML'}</small></div>
        <input id={fileInput} type="file" className="sr-only" accept=".json,.yaml,.yml,application/json,application/yaml,text/yaml"
          onChange={event => { chooseFile(event.currentTarget.files?.[0]); event.currentTarget.value = '' }} />
        <div className="source-file-actions">
          <label className="button secondary" htmlFor={fileInput}>{file ? 'Choose another file' : 'Browse files'}</label>
          {file && <button className="button secondary" type="button" onClick={() => setFile(undefined)}>Remove file</button>}
        </div>
      </div>
      <div className="form-divider" aria-hidden="true">or</div>
      <div className="field">
        <label htmlFor={urlInput}>OpenAPI URL</label>
        <input id={urlInput} type="url" name="openapi-url" placeholder="https://api.example.com/v3/api-docs" value={url}
          onChange={event => { setFile(undefined); setUrl(event.target.value); setLocalError('') }}
          aria-describedby={importHelp} aria-invalid={invalidAddress || undefined} autoComplete="off" spellCheck={false}
          list={approvedSources?.length ? `${urlInput}-destinations` : undefined} />
        {approvedSources?.length ? <datalist id={`${urlInput}-destinations`}>
          {approvedSources.map(option => <option key={option} value={option} />)}
        </datalist> : null}
        <small id={importHelp}>{invalidAddress ? 'Enter a complete HTTP or HTTPS URL.' : 'Enter a public URL that points directly to the OpenAPI document.'}</small>
      </div>
      <ErrorNotice message={localError || error} />
      <div className="wizard-inline-actions">
        <button className="button secondary" type="button" onClick={() => { if (confirm()) loadDemo() }}><StudioIcon name="play" />Try demo</button>
        {loaded && <button className="button secondary" type="button" onClick={() => setReplacing(false)}>Cancel</button>}
      </div>
    </fieldset>
    <StepFooter busy={busy} label="Import API" reason={!canImport ? 'Choose a file or enter a public URL.' : undefined} />
  </form>
}

function SourceResult({ state, source }: { state: StudioState; source?: SourceSummary }) {
  const counts = source?.counts ?? {
    discovered: state.operations.length,
    supported: state.operations.filter(operation => operation.status === 'SUPPORTED').length,
    requiresConfiguration: state.operations.filter(operation => operation.status === 'REQUIRES_CONFIGURATION').length,
    unsupported: state.operations.filter(operation => operation.status === 'UNSUPPORTED').length,
  }
  const problems = state.operations.filter(operation => !reviewable(operation) || operation.diagnostics.length)
  const mapped = new Set(source?.examples?.mappings.map(operation => operation.operation))
  const exportSetup = state.operations.filter(operation => mapped.has(operation.operationId)
    && !reviewable(operation) && !sandboxPostCandidate(operation)).length
  const unsupported = state.operations.filter(operation => operation.status === 'UNSUPPORTED' && !mapped.has(operation.operationId)).length
  const compatibilityDetails = counts.unsupported > 0
    ? `${counts.unsupported} unsupported ${counts.unsupported === 1 ? 'operation' : 'operations'}` : 'Review import notes'
  return <>
    <section className="source-overview" aria-label="Imported API">
      <span className="source-symbol"><StudioIcon name="check" /></span>
      <div><h2>{source?.title || (state.demo ? 'Ecommerce API' : 'OpenAPI imported')}</h2>
        <p>{[source?.label, source?.version ? `API ${source.version}` : '', source?.openApiVersion ? `OpenAPI ${source.openApiVersion}` : '']
          .filter(Boolean).join(' / ')}</p>
      </div>
    </section>
    {source?.examples && <>
      <dl className="source-counts" aria-label="Import coverage">
        <div><dt>Imported</dt><dd>{counts.discovered}</dd></div>
        <div><dt>Code available</dt><dd>{mapped.size}</dd></div>
        <div><dt>Configure after export</dt><dd>{exportSetup}</dd></div>
        <div><dt>Unsupported</dt><dd>{unsupported}</dd></div>
      </dl>
      {exportSetup > 0 && <p>Operations that require setup after export include placeholders and instructions in their projects.</p>}
    </>}
    {!!source?.examples?.excluded.length && <details className="section-details">
      <summary>Code generation notes</summary>
      <ul className="operation-list">{source.examples.excluded.map(item => <li key={item.operation} className="operation-row">
        <span className="endpoint"><Method method={item.method} /><code>{item.path}</code></span>
        <small className="operation-meta">{item.reason}</small>
      </li>)}</ul>
    </details>}
    <details className="section-details"><summary>Studio verification compatibility</summary>
      <dl className="source-counts" aria-label="Studio runtime coverage">
        <div><dt>Discovered</dt><dd>{counts.discovered}</dd></div>
        <div><dt>Studio supported</dt><dd>{counts.supported}</dd></div>
        <div><dt>Studio needs setup</dt><dd>{counts.requiresConfiguration}</dd></div>
        <div><dt>Studio unsupported</dt><dd>{counts.unsupported}</dd></div>
      </dl>
      {problems.length > 0 && <details className="section-details"><summary>{compatibilityDetails}</summary>
      <ul className="operation-list">{problems.map(operation => <li key={operation.operationId} className="operation-row">
        <span className="endpoint"><Method method={operation.method} /><code>{operation.pathTemplate}</code></span>
        <small className="operation-meta">{sandboxPostCandidate(operation) && !state.demo
          ? 'Sandbox POST. Review it after connecting to an approved Live sandbox.'
          : operation.diagnostics[0]?.message || (operation.method === 'POST'
            ? 'Sandbox POST locked. The local launcher must provision this operation.' : 'This operation stays blocked.')}</small>
      </li>)}</ul>
      </details>}
    </details>
  </>
}

function SourceExamples({ csrf, mappings, busy }: { csrf: string; mappings: QuickConversion['mappings']; busy: boolean }) {
  const exampleId = useId()
  const [operation, setOperation] = useState(mappings[0].operation)
  const [protocol, setProtocol] = useState('A2A')
  const [language, setLanguage] = useState('java')
  const [working, setWorking] = useState(false)
  const [error, setError] = useState('')
  const [example, setExample] = useState<QuickConversion>()

  function select(update: (value: string) => void, value: string) {
    update(value)
    setExample(undefined)
    setError('')
  }

  async function generate() {
    setWorking(true)
    setError('')
    try {
      const result = await studioRequest<QuickConversion>('/example', { csrf, method: 'POST', body: { operation, protocol, language } })
      setExample(result)
    } catch (failure) {
      setError((failure as Error).message)
    } finally {
      setWorking(false)
    }
  }

  async function exportProjects() {
    setWorking(true)
    setError('')
    try {
      await downloadExamples(protocol, language, csrf)
    } catch (failure) {
      setError((failure as Error).message)
    } finally {
      setWorking(false)
    }
  }

  return <details className="section-details studio-examples">
    <summary>Generate code</summary>
    <fieldset className="plain-fieldset wizard-fields" disabled={busy || working}>
      <div className="field"><label htmlFor={exampleId + '-operation'}>Example operation</label>
        <select id={exampleId + '-operation'} value={operation} onChange={event => select(setOperation, event.target.value)}>
          {mappings.map(item => <option value={item.operation} key={item.operation}>{item.method} {item.path} · {item.operation}</option>)}
        </select>
      </div>
      <div className="field"><label htmlFor={exampleId + '-protocol'}>Example protocol</label>
        <select id={exampleId + '-protocol'} value={protocol} onChange={event => select(setProtocol, event.target.value)}>
          <option>A2A</option><option>MCP</option>
        </select>
      </div>
      <div className="field"><label htmlFor={exampleId + '-language'}>Example language</label>
        <select id={exampleId + '-language'} value={language} onChange={event => select(setLanguage, event.target.value)}>
          {Object.entries({ ...primaryLanguages, ...additionalLanguages }).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select>
      </div>
      <div className="wizard-inline-actions">
        <button className="button primary" type="button" onClick={() => void exportProjects()}>
          <StudioIcon name="download" /> Download all projects
        </button>
        <button className="button secondary" type="button" onClick={() => void generate()}>Generate project</button>
        {example?.project && <button className="button secondary" type="button" onClick={() =>
          downloadExample(example.project!, protocol.toLowerCase() + '-' + language + '-agent.zip')}>Download project</button>}
      </div>
    </fieldset>
    <ErrorNotice message={error} />
    {example?.code && <pre tabIndex={0} aria-label="Generated example code"><code>{example.code}</code></pre>}
  </details>
}
