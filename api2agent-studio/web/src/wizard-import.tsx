import { useId, useState } from 'react'
import { ErrorNotice, Method } from './controls'
import { reviewable, sandboxPostCandidate } from './model'
import type { StudioState } from './model'
import { StudioIcon } from './studio-icons'
import { StepFooter } from './wizard-fields'
import type { SourceSummary } from './wizard-fields'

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
  const invalidAddress = address.length > 0 && !/^https:\/\/[^\s]+$/i.test(address)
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
        <small id={importHelp}>{invalidAddress ? 'Enter a complete HTTPS URL.' : approvedSources?.length
          ? 'Use an approved HTTPS source.' : 'No URLs are approved. Upload a file or configure an approved source.'}</small>
      </div>
      <ErrorNotice message={localError || error} />
      <div className="wizard-inline-actions">
        <button className="button secondary" type="button" onClick={() => { if (confirm()) loadDemo() }}><StudioIcon name="play" />Try demo</button>
        {loaded && <button className="button secondary" type="button" onClick={() => setReplacing(false)}>Cancel</button>}
      </div>
    </fieldset>
    <StepFooter busy={busy} label="Import API" reason={!canImport ? 'Choose a file or enter an HTTPS URL.' : undefined} />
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
    <dl className="source-counts">
      <div><dt>Discovered</dt><dd>{counts.discovered}</dd></div>
      <div><dt>Supported</dt><dd>{counts.supported}</dd></div>
      <div><dt>Needs setup</dt><dd>{counts.requiresConfiguration}</dd></div>
      <div><dt>Unsupported</dt><dd>{counts.unsupported}</dd></div>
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
  </>
}
