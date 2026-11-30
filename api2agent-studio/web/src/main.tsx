import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { downloadConfiguration, StudioError, studioRequest, takeBootstrap } from './api'
import { ErrorNotice, Status } from './controls'
import { newDraft, reviewChanges, reviewPayload, reviewable } from './model'
import type { Discovery, Json, Operation, ReportEntry, ReviewDraft, StudioState } from './model'
import { Connection, ImportSource, OperationSummary, Permissions, Protocols, StageHeader } from './setup'
import { Verification } from './verification'
import './studio.css'

const stages = [
  { label: 'Import', title: 'Import an OpenAPI document', description: 'Bring in a source API and select a read operation to review.' },
  { label: 'Connection', title: 'Review the upstream connection', description: 'Confirm the base URL and authentication required by the source API.' },
  { label: 'Protocols', title: 'Choose agent protocols', description: 'Select the interfaces that can expose this operation.' },
  { label: 'Permissions', title: 'Set operation permissions', description: 'Control the arguments, response fields, and destinations that the operation can use.' },
  { label: 'Verification', title: 'Verify a protocol invocation', description: 'Inspect discovery and exercise the reviewed operation through a protocol client.' },
] as const

function Masthead({ signedIn, busy, signOut }: { signedIn: boolean; busy: boolean; signOut: () => void }) {
  return <header className="masthead">
    <div className="masthead-inner">
      <div className="brand"><span className="brand-mark" aria-hidden="true"><span>{'{›}'}</span></span><span>API2Agent</span><span className="brand-divider" aria-hidden="true" /><span className="brand-product">Studio</span></div>
      {signedIn && <div className="session-actions"><span className="session-status"><span aria-hidden="true" />Local session</span>
        <button type="button" className="button sign-out" disabled={busy} onClick={signOut}>Sign out</button></div>}
    </div>
  </header>
}

function SignIn({ error }: { error: string }) {
  return <main className="signin-wrapper" id="main-content">
    <section className="signin-surface" aria-labelledby="signin-title">
      <h1 id="signin-title">Open your local Studio</h1>
      <p className="muted">Start or restart Studio from your terminal and open the one-time URL it prints.</p>
      <ErrorNotice message={error} />
    </section>
  </main>
}

function selectDefault(state: StudioState): Operation | undefined {
  return state.operations.find(operation => Object.hasOwn(state.reviews, operation.operationId))
    ?? state.operations.find(reviewable) ?? state.operations[0]
}

function App() {
  const [state, setState] = useState<StudioState>()
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const pending = useRef(false)

  useEffect(() => {
    let opening = false
    async function open(bootstrap: string | null) {
      if (opening) return
      opening = true
      try {
        setLoading(true)
        setError('')
        if (bootstrap) setState(await studioRequest('/session', { method: 'POST', body: { bootstrap } }))
        else setState(await studioRequest('/state'))
      } catch (failure) {
        if (bootstrap || !(failure instanceof StudioError && failure.status === 401)) setError((failure as Error).message)
      } finally {
        opening = false
        setLoading(false)
      }
    }
    function launch() {
      const bootstrap = takeBootstrap()
      if (bootstrap && !opening && !pending.current) void open(bootstrap)
    }
    void open(takeBootstrap())
    window.addEventListener('hashchange', launch)
    return () => window.removeEventListener('hashchange', launch)
  }, [])

  async function run<T>(operation: () => Promise<T>, success?: (result: T) => void): Promise<T | undefined> {
    if (pending.current) return undefined
    pending.current = true
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const result = await operation()
      success?.(result)
      return result
    } catch (failure) {
      if (state && failure instanceof StudioError && failure.status === 401) {
        setState(undefined)
        setError('The Studio session expired. Sign in to continue.')
      } else {
        setError((failure as Error).message)
      }
      return undefined
    } finally {
      pending.current = false
      setBusy(false)
    }
  }

  function signOut() {
    if (!state) return
    void run(() => studioRequest('/session', { method: 'DELETE', csrf: state.csrf }), () => setState(undefined))
  }

  return <>
    <a className="skip-link" href="#main-content">Skip to main content</a>
    <Masthead signedIn={!!state} busy={busy} signOut={signOut} />
    {loading ? <main id="main-content" className="signin-wrapper"><p role="status">Opening local Studio…</p></main> : state
      ? <Workbench key={state.csrf} state={state} setState={setState} busy={busy} error={error} message={message} setMessage={setMessage} setError={setError} run={run} />
      : <SignIn error={error} />}
  </>
}

function Workbench({ state, setState, busy, error, message, setMessage, setError, run }: {
  state: StudioState
  setState: (state: StudioState) => void
  busy: boolean
  error: string
  message: string
  setMessage: (message: string) => void
  setError: (message: string) => void
  run: <T>(operation: () => Promise<T>, success?: (result: T) => void) => Promise<T | undefined>
}) {
  const initial = selectDefault(state)
  const [selected, setSelected] = useState(initial?.operationId ?? '')
  const [drafts, setDrafts] = useState<Record<string, ReviewDraft>>({})
  const [stage, setStage] = useState(0)
  const [furthest, setFurthest] = useState(initial && Object.hasOwn(state.reviews, initial.operationId) ? 4 : 0)
  const focus = useRef(false)
  const stageContent = useRef<HTMLElement>(null)
  const operation = state.operations.find(item => item.operationId === selected)
  const review = operation && Object.hasOwn(state.reviews, selected) ? state.reviews[selected] : undefined
  const draft = operation ? Object.hasOwn(drafts, selected) ? drafts[selected] : newDraft(operation, state.demo, review) : undefined
  const inReview = operation && draft && reviewable(operation)

  useEffect(() => {
    if (focus.current) stageContent.current?.querySelector<HTMLElement>('#stage-title')?.focus()
    focus.current = false
  }, [stage])

  useEffect(() => {
    if (error) stageContent.current?.querySelector<HTMLElement>('[role="alert"]')?.focus()
  }, [error])

  function navigate(index: number) {
    if (stage === index) return
    focus.current = true
    setStage(index)
    setError('')
    setMessage('')
  }

  function advance(index: number) {
    setFurthest(Math.max(index, furthest))
    navigate(index)
  }

  function selectOperation(id: string) {
    setSelected(id)
    setError('')
    setMessage('')
    setFurthest(Object.hasOwn(state.reviews, id) && !Object.hasOwn(drafts, id) ? 4 : 0)
  }

  function replaceState(next: StudioState) {
    setState(next)
    setDrafts({})
    const first = selectDefault(next)
    setSelected(first?.operationId ?? '')
    setFurthest(first && Object.hasOwn(next.reviews, first.operationId) ? 4 : 0)
    setMessage(`${next.operations.length} ${next.operations.length === 1 ? 'operation' : 'operations'} loaded.`)
  }

  function change(update: Partial<ReviewDraft>) {
    if (!draft) return
    setDrafts(previous => ({ ...previous, [selected]: { ...draft, ...update } }))
    setFurthest(stage)
  }

  function approve() {
    if (!operation || !draft) return
    void run(async () => {
      const payload = reviewPayload(operation, draft)
      return reviewChanges(payload, review) ? studioRequest<StudioState>('/review', { method: 'POST', body: payload, csrf: state.csrf }) : state
    }, next => {
      setState(next)
      setDrafts(previous => {
        const updated = { ...previous }
        delete updated[selected]
        return updated
      })
      advance(4)
      setMessage('Operation approved.')
    })
  }

  return <main className="workspace" id="main-content">
    <div className="workspace-intro"><div><h1>API workspace</h1><p>Review and verify the REST operations you want to expose to agents.</p></div>
      {state.operations.length > 0 && <div className="workspace-status"><Status tone={state.demo ? 'accent' : 'neutral'}>{state.demo ? 'Demo source' : 'OpenAPI source'}</Status>
        <span>{Object.keys(state.reviews).length} of {state.operations.length} reviewed</span></div>}
    </div>
    <nav className="stage-nav" aria-label="Setup stages">
      <ol>{stages.map((item, index) => <li key={item.label}>
        <button type="button" className={`stage-button ${index === stage ? 'active-stage' : ''}`}
          onClick={() => navigate(index)} disabled={busy || index > furthest} aria-current={index === stage ? 'step' : undefined}>
          <span className="step-number" aria-hidden="true">{String(index + 1).padStart(2, '0')}</span><span>{item.label}</span>
        </button>
      </li>)}</ol>
    </nav>
    <div className="workspace-grid">
      <section className="work-panel" ref={stageContent} aria-labelledby="stage-title">
        <StageHeader title={stages[stage].title} description={stages[stage].description} />
        <div className="work-body">
          <ErrorNotice message={error} />
          <div className="notice-slot" role="status">{busy ? 'Working with the local runtime…' : message}</div>
          {stage === 0 && <>
            <ImportSource state={state} selected={selected} busy={busy} selectOperation={selectOperation}
              loadDemo={() => { void run(() => studioRequest<StudioState>('/demo', { method: 'POST', body: {}, csrf: state.csrf }), replaceState) }}
              importSource={file => { void run(async () => studioRequest<StudioState>('/import', {
                method: 'POST', body: { filename: file.name, source: await file.text() }, csrf: state.csrf,
              }), replaceState) }} />
            <div className="step-actions"><button type="button" className="button primary" disabled={busy || !inReview} onClick={() => advance(1)}>Continue to connection</button></div>
          </>}
          {inReview && stage === 1 && <Connection operation={operation} draft={draft} change={change} busy={busy} next={() => advance(2)} previous={() => navigate(0)} />}
          {inReview && stage === 2 && <Protocols operation={operation} draft={draft} change={change} busy={busy} next={() => advance(3)} previous={() => navigate(1)} />}
          {inReview && stage === 3 && <Permissions operation={operation} draft={draft} change={change} busy={busy} next={approve} previous={() => navigate(2)} approved={!!review} demo={state.demo} />}
          {inReview && stage === 4 && review && <Verification key={selected} state={state} operation={operation} review={review} busy={busy}
            previous={() => navigate(3)}
            inspect={mode => run(() => studioRequest<Discovery>('/inspect', { method: 'POST', body: { operation: selected, mode }, csrf: state.csrf }))}
            verify={(protocol, mode, confirmedLive, args) => run(() => studioRequest<ReportEntry>('/verify', {
              method: 'POST', body: { operation: selected, protocol, mode, confirmedLive, arguments: args() }, csrf: state.csrf,
            }), result => setState({ ...state, report: state.report.map(entry => entry.operation === selected && entry.mode === mode && entry.protocol === protocol ? result : entry) }))}
            storeSecret={(scheme, value) => { void run(async () => {
              await studioRequest('/secret', { method: 'POST', body: { operation: selected, scheme, value }, csrf: state.csrf })
              return studioRequest<StudioState>('/state')
            }, next => { setState(next); setMessage('Temporary credential set.') }) }}
            download={() => { void run(() => studioRequest<Json>('/configuration'), downloadConfiguration) }} />}
        </div>
      </section>
      <OperationSummary operation={operation} review={review} draft={draft} demo={state.demo} />
    </div>
  </main>
}

const mount = document.getElementById('root')
if (mount) createRoot(mount).render(<App />)
