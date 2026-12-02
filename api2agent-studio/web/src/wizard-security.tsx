import { useId, useState } from 'react'
import { Method, TypedFields } from './controls'
import { responseFields, reviewPayload, reviewable, sandboxPostAvailable, sandboxPostCandidate, sandboxPostPaths, usesNoAuthentication } from './model'
import type { Mode, Operation, ReviewDraft, StudioState } from './model'
import { StudioIcon } from './studio-icons'
import { StepFooter } from './wizard-fields'
import type { AccessSettings, WizardFormProps } from './wizard-fields'

export interface SecurityStepProps extends WizardFormProps {
  state: StudioState
  selected: string[]
  select: (operations: string[]) => void
  drafts: Record<string, ReviewDraft>
  changeReview: (operation: string, update: Partial<ReviewDraft>) => void
  safeReadConfirmed: boolean
  setSafeReadConfirmed: (reviewed: boolean) => void
  excluded: boolean
  setExcluded: (excluded: boolean) => void
  access: AccessSettings
  changeAccess: (update: Partial<AccessSettings>) => void
  mode: Mode
}

const perPage = 12

function requiresNoAuthenticationConfirmation(operation: Operation, draft: ReviewDraft, mode: Mode): boolean {
  return mode === 'LIVE' && reviewable(operation) && usesNoAuthentication(operation, draft.securityAlternative)
}

function validation(operation: Operation, draft: ReviewDraft | undefined, mode: Mode): string | undefined {
  if (!draft?.resourcePath.trim()) return `Choose the resource path for ${operation.operationId}.`
  if (responseFields(operation).length && !draft.outputPointers.length) return `Choose response fields for ${operation.operationId}.`
  if (mode === 'LIVE' && !draft.peers.trim()) return `Approve a destination for ${operation.operationId}.`
  if (requiresNoAuthenticationConfirmation(operation, draft, mode) && !draft.confirmedNoAuthentication) {
    return `Confirm that ${operation.operationId} needs no credentials.`
  }
  try {
    reviewPayload(operation, draft)
    return undefined
  } catch (failure) {
    return (failure as Error).message
  }
}

export function SecurityStep({ state, selected, select, drafts, changeReview, safeReadConfirmed, setSafeReadConfirmed,
  excluded, setExcluded, access, changeAccess, mode, busy, next, previous }: SecurityStepProps) {
  const searchId = useId()
  const filterId = useId()
  const tagId = useId()
  const [search, setSearch] = useState('')
  const [filter, setFilter] = useState('all')
  const [tag, setTag] = useState('all')
  const [page, setPage] = useState(0)
  const supported = state.operations.filter(reviewable)
  const reviewed = state.operations.filter(operation => selected.includes(operation.operationId))
  const hasReads = reviewed.some(reviewable)
  const hasSandboxPost = reviewed.some(sandboxPostCandidate)
  const canReview = (operation: Operation) => reviewable(operation) || sandboxPostAvailable(operation, state.wizard, state.demo)
  const hasUnsupported = state.operations.some(operation => operation.status === 'UNSUPPORTED')
  const tags = [...new Set(state.operations.flatMap(operation => operation.tags ?? []))].sort()
  const query = search.trim().toLowerCase()
  const filtered = state.operations.filter(operation => {
    if (tag !== 'all' && !operation.tags?.includes(tag)) return false
    if (filter === 'reads' && !reviewable(operation) || filter === 'blocked' && canReview(operation)
      || filter === 'selected' && !selected.includes(operation.operationId)) return false
    if (filter === 'needs-setup' && operation.status !== 'REQUIRES_CONFIGURATION') return false
    return !query || [operation.operationId, operation.method, operation.pathTemplate, ...(operation.tags ?? [])]
      .some(value => value.toLowerCase().includes(query))
  })
  const pages = Math.max(1, Math.ceil(filtered.length / perPage))
  const currentPage = Math.min(page, pages - 1)
  const reason = !reviewed.length ? 'Select an operation to continue.'
    : hasReads && !safeReadConfirmed ? 'Confirm the selected reads are safe to test.'
    : hasUnsupported && !excluded ? 'Confirm that unsupported operations stay excluded.'
    : reviewed.map(operation => validation(operation, drafts[operation.operationId], mode)).find(Boolean)

  function toggle(id: string) {
    select(selected.includes(id) ? selected.filter(item => item !== id) : [...selected, id])
    const operation = reviewed.find(item => item.operationId === id) ?? supported.find(item => item.operationId === id)
    if (operation && reviewable(operation)) setSafeReadConfirmed(false)
    if (selected.includes(id) && operation && sandboxPostCandidate(operation)) changeReview(id, { sandboxPost: false })
  }

  return <form className="wizard-form" onSubmit={event => { event.preventDefault(); if (!reason && !busy) next() }}>
    <fieldset className="plain-fieldset wizard-fields" disabled={busy}>
      <div className="operation-toolbar">
        <div className="field"><label htmlFor={searchId}>Search operations</label>
          <input id={searchId} type="search" placeholder="Find by method, path or name" value={search} onChange={event => { setSearch(event.target.value); setPage(0) }} />
        </div>
        <div className="field"><label htmlFor={filterId}>Show</label>
          <select id={filterId} value={filter} onChange={event => { setFilter(event.target.value); setPage(0) }}>
            <option value="all">All operations</option><option value="reads">Read candidates</option>
            <option value="blocked">Blocked</option><option value="selected">Selected</option><option value="needs-setup">Needs setup</option>
          </select>
        </div>
        {tags.length > 0 && <div className="field"><label htmlFor={tagId}>Tag</label><select id={tagId} value={tag} onChange={event => { setTag(event.target.value); setPage(0) }}>
          <option value="all">All tags</option>{tags.map(item => <option key={item}>{item}</option>)}
        </select></div>}
      </div>
      <div className="wizard-inline-actions operation-selection"><span role="status">{selected.length} selected</span>
        <button className="button secondary" type="button" disabled={!supported.length} onClick={() => {
          const posts = reviewed.filter(sandboxPostCandidate).map(operation => operation.operationId)
          select([...posts, ...supported.slice(0, 24 - posts.length).map(operation => operation.operationId)])
          setSafeReadConfirmed(false)
        }}>Select read candidates</button>
      </div>
      <ul className="operation-list" aria-label="Imported operations">
        {filtered.slice(currentPage * perPage, (currentPage + 1) * perPage).map(operation => {
          const allowed = canReview(operation)
          const post = sandboxPostCandidate(operation)
          const marked = selected.includes(operation.operationId)
          return <li className={`operation-row${marked ? ' is-selected' : ''}`} key={operation.operationId}>
            <label className="operation-choice">
              <input type="checkbox" checked={marked} disabled={!allowed || !marked && selected.length >= 24} onChange={() => toggle(operation.operationId)} />
              <span className="operation-line"><span className="endpoint"><Method method={operation.method} /><code>{operation.pathTemplate}</code></span>
                <small className="operation-meta">{operation.operationId}</small></span>
              {!allowed ? <span className="operation-status"><StudioIcon name="lock" />{operation.status === 'UNSUPPORTED' ? 'Unsupported'
                : operation.method === 'POST' ? 'Sandbox POST locked' : 'Write blocked'}</span>
                : post ? <small className="operation-status">Sandbox POST</small>
                  : !state.demo && operation.status === 'REQUIRES_CONFIGURATION' && <small className="operation-status">Needs setup</small>}
            </label>
            {operation.status === 'UNSUPPORTED' && operation.diagnostics[0] && <small className="operation-reason">{operation.diagnostics[0].message}</small>}
            {post && !allowed && <small className="operation-reason">Choose Live and a provisioned Sandbox destination in Connection.</small>}
            {!post && operation.method === 'POST' && operation.status !== 'UNSUPPORTED' &&
              <small className="operation-reason">The local launcher must provision this operation before it can be reviewed.</small>}
          </li>
        })}
      </ul>
      {!filtered.length && <p className="muted">No matching operations.</p>}
      {pages > 1 && <div className="wizard-inline-actions operation-pager">
        <button type="button" className="button secondary" disabled={currentPage === 0} onClick={() => setPage(currentPage - 1)}>Previous page</button>
        <span>Page {currentPage + 1} of {pages}</span>
        <button type="button" className="button secondary" disabled={currentPage === pages - 1} onClick={() => setPage(currentPage + 1)}>Next page</button>
      </div>}
      {reviewed.length > 0 && <div className="security-review-list">{reviewed.map(operation => drafts[operation.operationId] &&
        <OperationSettings key={operation.operationId} operation={operation} draft={drafts[operation.operationId]} mode={mode}
          change={update => changeReview(operation.operationId, update)} />)}</div>}
      {(hasReads || !hasSandboxPost && supported.length > 0) && <label className="check"><input type="checkbox" checked={safeReadConfirmed} disabled={!hasReads}
        onChange={event => setSafeReadConfirmed(event.target.checked)} />{hasSandboxPost ? 'I confirm the selected reads are safe to test' : 'Only reviewed read operations are allowed'}</label>}
      {hasUnsupported && <label className="check"><input type="checkbox" checked={excluded} onChange={event => setExcluded(event.target.checked)} />Exclude unsupported operations</label>}
      {hasSandboxPost ? <div className="wizard-inline-status"><StudioIcon name="lock" /><span>Sandbox POST approvals are for local testing only.</span></div>
        : <AccessReview access={access} change={changeAccess} selected={reviewed} drafts={drafts} />}
      <div className="wizard-inline-status"><StudioIcon name="shield" /><strong>Deny by default</strong></div>
    </fieldset>
    <StepFooter previous={previous} busy={busy} reason={reason} />
  </form>
}

function OperationSettings({ operation, draft, mode, change }: {
  operation: Operation; draft: ReviewDraft; mode: Mode; change: (update: Partial<ReviewDraft>) => void
}) {
  const path = useId()
  const post = sandboxPostCandidate(operation)
  const paths = post ? sandboxPostPaths(operation, draft.serverUrl) : []
  const options = responseFields(operation)
  const selected = draft.outputPointers
  const previous = selected.filter(pointer => !options.some(option => option.pointer === pointer))
    .map(pointer => ({ pointer, label: pointer || 'Response value' }))
  const fixed = operation.parameters.filter(parameter => parameter.location !== 'path')
  return <section className="review-settings" aria-label={operation.operationId}>
    <div className="endpoint"><Method method={operation.method} /><code>{operation.pathTemplate}</code></div>
    <div className="field"><label htmlFor={path}>Approved resource path</label>
      {post && paths.length > 1 ? <select id={path} value={draft.resourcePath} required onChange={event => change({ resourcePath: event.target.value })}>
        {paths.map(value => <option key={value}>{value}</option>)}
      </select> : <input id={path} value={draft.resourcePath} required readOnly={post}
        onChange={event => change({ resourcePath: event.target.value })} placeholder={operation.pathTemplate} spellCheck={false} />}
    </div>
    {requiresNoAuthenticationConfirmation(operation, draft, mode) && <label className="check credential-switch">
      <input className="sr-only" type="checkbox" role="switch" checked={draft.confirmedNoAuthentication}
        onChange={event => change({ confirmedNoAuthentication: event.target.checked })} />
      <span className="switch-track" aria-hidden="true" />
      <span>This operation does not require credentials</span>
    </label>}
    {fixed.length > 0 && <details className="section-details" open={fixed.some(parameter => parameter.required)}>
      <summary>Fixed request inputs</summary><TypedFields parameters={fixed} values={draft.argumentProfile} fixed
        onChange={argumentProfile => change({ argumentProfile })} />
    </details>}
    {!post && (options.length > 0 || previous.length > 0) && <details className="section-details" open>
      <summary>Response fields</summary>
      <div className="response-field-grid">{[...options, ...previous].map(({ pointer, label }) =>
        <label className="check" key={pointer}><input type="checkbox" checked={selected.includes(pointer)} onChange={event => {
          const next = event.target.checked ? [...selected, pointer] : selected.filter(item => item !== pointer)
          change({ outputPointers: next })
        }} />{label}</label>)}</div>
    </details>}
    {post && <>
      <small>Only the boolean <code>/ok</code> response field is visible.</small>
      <label className="check notice notice-warning"><input type="checkbox" checked={draft.sandboxPost}
        onChange={event => change({ sandboxPost: event.target.checked })} />
        <span>I approve this POST for the sandbox only. It can change sandbox data and must never target production.</span>
      </label>
    </>}
  </section>
}

function AccessReview({ access, change, selected, drafts }: {
  access: AccessSettings; change: (update: Partial<AccessSettings>) => void; selected: Operation[]; drafts: Record<string, ReviewDraft>
}) {
  const id = useId()
  const fields = [
    ['publicOrigin', 'Public HTTPS origin'], ['issuer', 'Trusted issuer'], ['subjects', 'Authorized caller subjects'],
    ['serviceIdentity', 'Upstream service identity'], ['runtimeImage', 'Pinned runtime image'],
  ] as const
  return <details className="section-details access-settings"><summary>Who can access this service? <span>{access.kind === 'local' ? 'Local test only' : 'Protected service'}</span></summary>
    <fieldset className="plain-fieldset wizard-fields"><legend className="sr-only">Caller access</legend>
      <label className="check"><input type="radio" name={`${id}-access`} checked={access.kind === 'local'} onChange={() => change({ kind: 'local' })} />Local test only</label>
      <label className="check"><input type="radio" name={`${id}-access`} checked={access.kind === 'protected'} onChange={() => change({ kind: 'protected' })} />Protected service</label>
      {access.kind === 'protected' && <>
        {fields.map(([field, label]) => <div className="field" key={field}><label htmlFor={`${id}-${field}`}>{label}</label>
          <input id={`${id}-${field}`} value={access[field]} type={field === 'publicOrigin' || field === 'issuer' ? 'url' : 'text'}
            onChange={event => change({ [field]: event.target.value })} autoComplete="off" />
          {field === 'publicOrigin' && access.publicOrigin && <small>A2A and MCP audiences end with /a2a and /mcp.</small>}
        </div>)}
        <div className="field"><label htmlFor={`${id}-key`}>RSA public key</label><textarea id={`${id}-key`} rows={3} value={access.publicKeyPem}
          onChange={event => change({ publicKeyPem: event.target.value })} spellCheck={false} /></div>
        {selected.flatMap(operation => {
          const alternative = Number(drafts[operation.operationId]?.securityAlternative ?? NaN)
          return Object.keys(operation.security.alternatives[alternative] ?? {}).map(scheme => {
            const key = `${operation.operationId}:${scheme}`
            return <div className="field" key={key}><label htmlFor={`${id}-${key}`}>{operation.operationId} {scheme} file reference</label>
              <input id={`${id}-${key}`} value={access.credentialRefs[key] ?? ''} placeholder="file:upstream_key"
                onChange={event => change({ credentialRefs: { ...access.credentialRefs, [key]: event.target.value } })} autoComplete="off" />
            </div>
          })
        })}
      </>}
    </fieldset>
  </details>
}
