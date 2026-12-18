import { useEffect, useRef, useState } from 'react'
import type { Dispatch, SetStateAction } from 'react'
import { createRoot } from 'react-dom/client'
import { DeploymentControls } from './agent-delivery'
import { productionA2a } from './a2a-client'
import { downloadConfiguration, downloadDeployment, downloadLocalAgent, downloadLocalConnection, readStudioStateAfterInterruption,
  openStudioSession, recoverStudioResult, repeatStudioRequest, studioBootstrap, StudioError, studioRequest } from './api'
import { ErrorNotice } from './controls'
import { StudioInspection } from './inspection'
import { draftResourcePath, fieldKey, knownPeers, newDraft, reviewChanges, reviewPayload, reviewable, sampleInput, sandboxPostAvailable,
  sandboxPostCandidate, sandboxPostExportReason, sandboxPostPaths, usesNoAuthentication } from './model'
import type { Discovery, Json, Mode, Operation, Protocol, ReportEntry, ReviewDraft, StudioState } from './model'
import { useProjectCheckout } from './project-checkout'
import { StudioIcon } from './studio-icons'
import { Verification } from './verification'
import { AgentStep, ConnectionStep, ImportStep, SecurityStep } from './wizard-forms'
import type { AccessSettings, AgentSettings, ConnectionSettings } from './wizard-forms'
import './studio.css'

const steps = [
  { name: 'Import', title: 'Import your OpenAPI', help: 'Upload a file or enter its URL.', icon: 'file' },
  { name: 'Connection', title: 'Connect to your API', help: 'Choose how to test the converted API.', icon: 'plug' },
  { name: 'Agent', title: 'Configure your agent', help: '', icon: 'a2a' },
  { name: 'Security', title: 'Choose what to expose', help: 'Only selected operations can be used.', icon: 'shield' },
  { name: 'Test', title: 'Test your agent', help: 'Run a request through your converted API.', icon: 'play' },
] as const

type Runner = <T>(task: () => Promise<T>, done?: (value: T) => void) => Promise<T | undefined>
type Credential = { value: string } | { reference: string }

type VerificationKey = Pick<ReportEntry, 'operation' | 'protocol' | 'mode'>

function matchesVerification(entry: VerificationKey, request: VerificationKey): boolean {
  return entry.operation === request.operation && entry.protocol === request.protocol && entry.mode === request.mode
}

function deploymentSettings(state: StudioState): AccessSettings {
  return { publicOrigin: '', issuer: '', publicKeyPem: '', runtimeImage: state.runtimeImage ?? '',
    subjects: '', serviceIdentity: 'api2agent-upstream', credentialRefs: {} }
}

function Header({ connected, busy, mode, signOut }: { connected: boolean; busy: boolean; mode?: Mode; signOut: () => void }) {
  return <header className="masthead"><div className="masthead-inner">
    <div className="brand"><span className="brand-mark"><StudioIcon name="a2a" /></span><span>API2Agent <span className="brand-product">Studio</span></span></div>
    <div className="session-actions">
      <a className="button quiet" href="/" aria-label="Back to converter">Converter</a>
      {connected && <>
        {mode && <span className={`mode-chip mode-${mode.toLowerCase()}`}><StudioIcon name={mode === 'MOCK' ? 'box' : 'plug'} />{mode === 'MOCK' ? 'Mock' : 'Live'}</span>}
        <button className="button quiet" type="button" disabled={busy} onClick={signOut}>Sign out</button>
      </>}
    </div>
  </div></header>
}

function App() {
  const [state, setState] = useState<StudioState>()
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [mode, setMode] = useState<Mode>()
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
        setState(window.location.origin === 'https://studio.api2agents.com'
          ? await studioRequest<StudioState>('/session', { method: 'POST', body: {}, signal: AbortSignal.timeout(10000) })
          : bootstrap ? await openStudioSession(bootstrap)
          : await studioRequest('/state', { signal: AbortSignal.timeout(5000) }))
      } catch (failure) {
        if (bootstrap || !(failure instanceof StudioError && failure.status === 401)) setError((failure as Error).message)
      } finally {
        opening = false
        setLoading(false)
      }
    }
    function launch() {
      const bootstrap = studioBootstrap()
      if (bootstrap && !opening && !pending.current) void open(bootstrap)
    }
    void open(studioBootstrap())
    window.addEventListener('hashchange', launch)
    return () => window.removeEventListener('hashchange', launch)
  }, [])

  const run: Runner = async (task, done) => {
    if (pending.current) return undefined
    pending.current = true
    setBusy(true)
    setError('')
    try {
      const value = await task()
      done?.(value)
      return value
    } catch (failure) {
      if (failure instanceof StudioError && failure.status === 401) {
        setState(undefined)
        setMode(undefined)
        setError('Open a new Studio session to continue.')
      } else setError((failure as Error).message)
      return undefined
    } finally {
      pending.current = false
      setBusy(false)
    }
  }

  return <>
    <a className="skip-link" href="#main-content">Skip to main content</a>
    <Header connected={!!state} busy={busy} mode={mode} signOut={() => {
      if (state) void run(() => studioRequest('/session', { method: 'DELETE', csrf: state.csrf }), () => { setState(undefined); setMode(undefined) })
    }} />
    {loading ? <main id="main-content" className="signin-wrapper"><p role="status">Opening Studio…</p></main> : state
      ? <Wizard key={state.csrf} state={state} setState={setState} busy={busy} error={error} run={run} setError={setError} showMode={setMode} />
      : <main id="main-content" className="signin-wrapper"><section className="signin-surface">
        <span className="source-symbol"><StudioIcon name="lock" /></span>
        {window.location.origin === 'https://studio.api2agents.com'
          ? <button className="button primary" onClick={() => window.location.reload()}>Open Studio Pro</button>
          : <><h1>Open your local Studio</h1><p>Start Studio from your terminal to open a browser session.</p></>}
        <ErrorNotice message={error} />
      </section></main>}
  </>
}

function Wizard({ state, setState, busy, error, run, setError, showMode }: {
  state: StudioState; setState: Dispatch<SetStateAction<StudioState | undefined>>; busy: boolean; error: string; run: Runner;
  setError: (value: string) => void; showMode: (mode?: Mode) => void;
}) {
  const [stage, setStage] = useState(0)
  const [furthest, setFurthest] = useState(Object.keys(state.reviews).length ? 4 : 0)
  const [drafts, setDrafts] = useState<Record<string, ReviewDraft>>({})
  const [anonymousOverrides, setAnonymousOverrides] = useState<Record<string, boolean>>({})
  const [selected, setSelected] = useState(Object.keys(state.reviews))
  const [safeReadConfirmed, setSafeReadConfirmed] = useState(() => state.operations.some(
    item => reviewable(item) && Object.hasOwn(state.reviews, item.operationId)))
  const [excluded, setExcluded] = useState(!!selected.length)
  const [agent, setAgent] = useState<AgentSettings>(() => agentSettings(state))
  const [connection, setConnection] = useState<ConnectionSettings>(() => connectionSettings(state))
  const [connectionOperationId, setConnectionOperationId] = useState('')
  const [access, setAccess] = useState(() => deploymentSettings(state))
  const [testOperation, setTestOperation] = useState('')
  const [inspection, setInspection] = useState(false)
  const [connectionStatus, setConnectionStatus] = useState<{ ok: boolean; message: string }>()
  const [localA2aResult, setLocalA2aResult] = useState<{ endpoint: string; operation: string; body: Json }>()
  const title = useRef<HTMLHeadingElement>(null)
  const panel = useRef<HTMLElement>(null)
  const focus = useRef(false)
  const pendingInvalidations = useRef(new Map<string | undefined, Protocol[] | undefined>())
  const invalidation = useRef<Promise<void> | undefined>(undefined)
  const checkout = useProjectCheckout(state.csrf, state.source, () => navigate(0))
  const connectionOperations = state.operations.filter(operation => reviewable(operation) || !state.demo && sandboxPostCandidate(operation))
  const connectionOperation = connectionOperations.find(operation => operation.operationId === connectionOperationId)
    ?? state.operations.find(operation => state.demo && operation.operationId === 'getProduct')
    ?? connectionOperations.find(operation => state.reviews[operation.operationId]?.sandboxPost)
    ?? state.operations.find(operation => reviewable(operation) && (!!state.wizard?.serverUrl && operation.serverOptions.includes(state.wizard.serverUrl)))
    ?? connectionOperations[0]
  const reviewCandidates = state.operations.filter(item => reviewable(item) || sandboxPostAvailable(item, state.wizard, state.demo))
  const selectedCandidates = selected.filter(id => reviewCandidates.some(item => item.operationId === id))
  const approved = state.operations.filter(item => Object.hasOwn(state.reviews, item.operationId))
  const operation = approved.find(item => item.operationId === testOperation)
    ?? approved.find(item => state.demo && item.operationId === 'getProduct')
    ?? approved.find(item => item.parameters.every(parameter => !parameter.required)) ?? approved[0]
  const connectionDraft = connectionOperation ? draftFor(connectionOperation) : undefined

  useEffect(() => {
    if (focus.current) title.current?.focus()
    focus.current = false
    showMode(stage === 0 && !inspection ? undefined : connection.mode)
  }, [stage, inspection, connection.mode, showMode])

  useEffect(() => {
    if (error) {
      const invalid = panel.current?.querySelector<HTMLElement>('[aria-invalid="true"], input:invalid, select:invalid')
      ;(invalid ?? panel.current?.querySelector<HTMLElement>('[role="alert"]'))?.focus()
    }
  }, [error])

  function post<T>(path: string, body: unknown, connectionFailure?: string) {
    return studioRequest<T>(path, { method: 'POST', csrf: state.csrf, body, connectionFailure })
  }

  function draftFor(item: Operation, reviewing = false): ReviewDraft {
    const review = state.reviews[item.operationId]
    const value = drafts[item.operationId] ?? newDraft(item, connection.mode === 'MOCK', review)
    if (sandboxPostCandidate(item)) {
      const currentDestination = state.wizard?.serverUrl ?? ''
      const serverUrl = reviewing ? currentDestination
        : value.serverUrl || (item.sandboxPostDestinations?.includes(currentDestination) ? currentDestination : '')
      const paths = sandboxPostPaths(item, serverUrl)
      const fits = value.serverUrl === serverUrl && paths.includes(value.resourcePath)
      return { ...value, serverUrl, peers: knownPeers(item, serverUrl).join('\n'), protocols: agent.protocols,
        resourcePath: fits ? value.resourcePath : paths[0] ?? '',
        sandboxPost: fits && value.sandboxPost, liveAllowed: connection.mode === 'LIVE' }
    }
    if (connection.mode === 'LIVE') {
      const serverUrl = value.serverUrl || state.wizard?.serverUrl || ''
      return { ...value, serverUrl, peers: knownPeers(item, serverUrl).join('\n'), liveAllowed: true, protocols: agent.protocols,
        confirmedNoAuthentication: reviewing && usesNoAuthentication(item, value.securityAlternative)
          ? anonymousOverrides[item.operationId] ?? true : value.confirmedNoAuthentication,
        ...draftResourcePath(item, serverUrl, false, value) }
    }
    const serverUrl = value.serverUrl || item.serverOptions[0] || 'https://mock.invalid'
    const alternative = value.securityAlternative || (item.security.alternatives.length ? '0' : '')
    const anonymous = !item.security.alternatives.length || !Object.keys(item.security.alternatives[Number(alternative)] ?? {}).length
    return { ...value, serverUrl, securityAlternative: alternative, liveAllowed: false, peers: '',
      confirmedNoAuthentication: anonymous, protocols: agent.protocols,
      ...draftResourcePath(item, serverUrl, true, value),
      argumentProfile: { ...Object.fromEntries(item.parameters.filter(parameter => parameter.required && parameter.location !== 'path')
        .map(parameter => [fieldKey(parameter), sampleInput(parameter)])), ...value.argumentProfile } }
  }

  function navigate(next: number) {
    if (next !== stage || inspection) {
      focus.current = true
      setStage(next)
      setInspection(false)
    }
    setError('')
  }

  function advance(next: number) {
    setFurthest(value => Math.max(value, next))
    navigate(next)
  }

  function flushInvalidations() {
    const queue = pendingInvalidations.current
    if (invalidation.current || !queue.size) return invalidation.current
    const request = (async () => {
      while (queue.size) {
        const [operation, protocols] = queue.entries().next().value!
        await repeatStudioRequest(() => post('/invalidate-results', { operation, protocols }),
          'Studio did not respond while clearing previous test results. Try again when the local session is reachable.')
        if (queue.get(operation) === protocols) queue.delete(operation)
      }
    })().finally(() => {
      if (invalidation.current === request) invalidation.current = undefined
    })
    invalidation.current = request
    return request
  }

  function changed(item?: string, retryProtocols?: Protocol[]) {
    setFurthest(value => Math.min(stage, value))
    setConnectionStatus(undefined)
    const affected = (entry: ReportEntry) => (!item || item === entry.operation) && (!retryProtocols || retryProtocols.includes(entry.protocol))
    const hasEvidence = state.report.some(entry => affected(entry) && entry.status !== 'UNTESTED')
    if (hasEvidence) setState({ ...state, report: state.report.map(entry => affected(entry)
      ? { operation: entry.operation, protocol: entry.protocol, mode: entry.mode, status: 'UNTESTED' } : entry) })
    if (hasEvidence || retryProtocols) {
      const queue = pendingInvalidations.current
      const previous = queue.get(item)
      if (!retryProtocols || !queue.has(item)) queue.set(item, retryProtocols)
      else if (previous) queue.set(item, [...new Set([...previous, ...retryProtocols])])
    }
    if (hasEvidence && !retryProtocols) void flushInvalidations()?.catch(() => {
      setError('Studio could not clear the previous test results. Try again.')
    })
  }

  function replace(next: StudioState) {
    setState(next)
    setDrafts({})
    setAnonymousOverrides({})
    setSelected([])
    setSafeReadConfirmed(false)
    setExcluded(false)
    setAgent(agentSettings(next))
    setConnection(connectionSettings(next))
    setConnectionOperationId('')
    setAccess(deploymentSettings(next))
    setConnectionStatus(undefined)
    setFurthest(0)
    setStage(0)
    setInspection(false)
    setTestOperation('')
    pendingInvalidations.current = new Map()
    invalidation.current = undefined
  }

  function changeDraft(item: Operation, update: Partial<ReviewDraft>) {
    const draft = draftFor(item, stage === 3)
    const resetPost = sandboxPostCandidate(item) && ['serverUrl', 'securityAlternative', 'resourcePath', 'argumentProfile', 'liveAllowed']
      .some(field => Object.hasOwn(update, field))
    const serverUrl = update.serverUrl?.trim() ?? draft.serverUrl.trim()
    const serverChanged = serverUrl !== draft.serverUrl.trim()
    const modeChanged = update.liveAllowed !== undefined && update.liveAllowed !== draft.liveAllowed
    const resource = sandboxPostCandidate(item) ? {} : update.resourcePath !== undefined ? { resourcePathSource: 'edited' as const }
      : draftResourcePath(item, serverUrl, !(update.liveAllowed ?? draft.liveAllowed), draft)
    if (stage === 3 && update.confirmedNoAuthentication !== undefined) {
      const confirmed = update.confirmedNoAuthentication
      setAnonymousOverrides(previous => ({ ...previous, [item.operationId]: confirmed }))
    }
    setDrafts(previous => ({ ...previous, [item.operationId]: { ...draft, ...resource, ...update, ...(resetPost ? { sandboxPost: false } : {}) } }))
    if (modeChanged || serverChanged || stage === 3 && reviewable(item)) setSafeReadConfirmed(false)
    changed()
  }

  function selectConnectionOperation(id: string) {
    const item = connectionOperations.find(candidate => candidate.operationId === id)
    if (!item) return
    const destination = connectionDraft?.serverUrl ?? ''
    const compatible = sandboxPostCandidate(item) ? item.sandboxPostDestinations?.includes(destination)
      : item.serverOptions.length === 0 || item.serverOptions.includes(destination)
    const next = draftFor(item)
    const serverUrl = compatible ? destination : next.serverUrl
    if (next.serverUrl !== serverUrl) changeDraft(item, { serverUrl })
    if (destination !== serverUrl) setConnection(value => ({ ...value, destinationConfirmed: false, productionConfirmed: false }))
    setConnectionOperationId(id)
    setConnectionStatus(undefined)
  }

  function saveConnection(next: number) {
    const destination = connection.mode === 'LIVE' ? connectionDraft?.serverUrl.trim() : ''
    void run(async () => {
      await flushInvalidations()
      return post<StudioState>('/wizard', { ...connection, serverUrl: destination })
    }, value => { setState(value); advance(next) })
  }

  function checkConnection() {
    if (!connectionOperation || !connectionDraft) return
    void run(async () => {
      const serverUrl = connectionDraft.serverUrl.trim()
      await flushInvalidations()
      setState(await post<StudioState>('/wizard', { ...connection, serverUrl }))
      return post<{ message: string }>('/check-connection', { operation: connectionOperation.operationId, serverUrl,
        securityAlternative: connectionDraft.securityAlternative === '' ? undefined : Number(connectionDraft.securityAlternative) })
    }, value => setConnectionStatus({ ok: true, message: value.message }))
  }

  async function saveCredential(item: Operation, scheme: string, credential: Credential) {
    const settings = draftFor(item)
    const next = await run(async () => {
      if (sandboxPostCandidate(item)) {
        await flushInvalidations()
        setState(await post<StudioState>('/wizard', { ...connection, serverUrl: settings.serverUrl.trim() }))
      }
      await post('/secret', { operation: item.operationId, scheme, ...credential, serverUrl: settings.serverUrl.trim(),
        securityAlternative: settings.securityAlternative === '' ? undefined : Number(settings.securityAlternative) })
      return studioRequest<StudioState>('/state')
    }, setState)
    return !!next
  }

  function approve() {
    void run(async () => {
      await flushInvalidations()
      const selectedOperations = reviewCandidates.filter(item => selectedCandidates.includes(item.operationId))
      const operations = selectedOperations.map(item => ({
        ...reviewPayload(item, draftFor(item, true)), excludedUnsupported: excluded,
      }))
      if (operations.length === approved.length && operations.every(item => !reviewChanges(item, state.reviews[item.operation]))) {
        return state
      }
      return post<StudioState>('/reviews', { operations, confirmedRead: safeReadConfirmed && selectedOperations.some(reviewable) })
    }, value => { setState(value); setTestOperation(''); advance(4) })
  }

  const report = state.report.filter(item => item.mode === connection.mode && item.status === 'PASSED')
  const remaining = approved.reduce((count, item) => count + state.reviews[item.operationId].protocols.filter(protocol =>
    !report.some(result => result.operation === item.operationId && result.protocol === protocol)).length, 0)
  const modeName = connection.mode === 'MOCK' ? 'Mock' : 'Live'
  const pendingLive = connection.mode === 'LIVE' && approved.some(item => !state.reviews[item.operationId].peers.length)
  const template = !state.demo && (connection.mode === 'MOCK' || pendingLive)
  const exportLabel = template ? 'Export deployment template' : 'Export deployment'
  const sandboxExportReason = sandboxPostExportReason(state.reviews)
  const exportReason = sandboxExportReason ?? (state.demo ? 'Import your own API to export a deployment.'
    : !state.deploymentEnabled ? 'Open Studio from the CLI to export a deployment.'
    : !approved.length ? 'Review an operation before exporting.'
    : remaining && !pendingLive ? `${remaining} ${modeName} ${remaining === 1 ? 'check still needs to pass' : 'checks still need to pass'}.`
    : template ? ''
    : !productionA2a(access.publicOrigin) || ![access.issuer, access.publicKeyPem, access.runtimeImage, access.subjects, access.serviceIdentity].every(value => value.trim())
      ? 'Complete Deployment settings.'
      : approved.some(item => state.reviews[item.operationId].credentials.some(scheme => !access.credentialRefs[`${item.operationId}:${scheme}`]?.startsWith('file:')))
        ? 'Add a mounted file reference for each credential.' : '')
  const inspect = (mode: Mode) => run(async () => {
    await flushInvalidations()
    return repeatStudioRequest(() => post<Discovery>('/inspect', { operation: operation?.operationId, mode }),
      'Studio did not respond during protocol discovery. Try again when the local session is reachable.')
  })
  const exportPackage = () => { if (!exportReason) void run(async () => {
    await flushInvalidations()
    await downloadDeployment(template ? {} : packageSettings(state, access), state.csrf)
  }) }
  const deployment = <DeploymentControls state={state} settings={access} reason={exportReason} label={exportLabel}
    configure={connection.mode === 'LIVE' && !template && !!state.deploymentEnabled && !state.demo && !sandboxExportReason}
    change={update => { setAccess(value => ({ ...value, ...update })); setError('') }}
    download={exportPackage} busy={busy} />
  const check = operation && <Verification key={`${operation.operationId}:${connection.mode}`} state={state} operation={operation}
    review={state.reviews[operation.operationId]} busy={busy} mode={connection.mode} agentName={agent.name} selectOperation={setTestOperation}
    inspect={inspect} verify={request => run(async () => {
      await flushInvalidations()
      const connectionFailure = request.confirmedPost
        ? 'Studio lost the connection. Check the sandbox for the outcome before sending another POST.' : undefined
      const attemptId = request.confirmedPost ? undefined : crypto.randomUUID()
      const submit = () => post<ReportEntry>('/verify', { ...request, attemptId }, connectionFailure)
      const result = attemptId ? await repeatStudioRequest(submit,
        `Studio did not return the ${request.protocol} test result. Try again when the local session is reachable.`, async () => {
        const latest = await studioRequest<StudioState>('/state')
        if (latest.csrf !== state.csrf) throw new StudioError(401, 'SESSION_CHANGED', 'Open a new Studio session to continue.')
        return latest.report.find(entry => entry.attemptId === attemptId && matchesVerification(entry, request))
      }) : await submit()
      setState(current => current && { ...current, report: current.report.map(entry =>
        matchesVerification(entry, result) ? result : entry) })
      return result
    })} previous={() => navigate(3)} openStudio={inspection ? undefined : () => setInspection(true)}
    deployment={deployment} deploymentOrigin={access.publicOrigin}
    invalidateEvidence={retryProtocols => changed(operation.operationId, retryProtocols)}
    local={state.localAgentAvailable ? {
      addresses: state.localAgent, canDownload: !!state.localPackageAvailable,
      start: () => { void run(() => recoverStudioResult(() => post<StudioState>('/local-start', {}), async () => {
        const latest = await readStudioStateAfterInterruption<StudioState>()
        return latest?.localAgent ? latest : undefined
      }), next => { setLocalA2aResult(undefined); setState(next) }) },
      stop: () => { void run(() => post<StudioState>('/local-stop', {}), next => { setLocalA2aResult(undefined); setState(next) }) },
      download: () => { void run(() => downloadLocalAgent(state.csrf)) },
      connection: () => { void run(() => post('/local-connection', {}), downloadLocalConnection) },
      call: (protocol, args) => run(() => post<Json>('/local-call', {
        operation: operation.operationId, protocol, arguments: args, confirmedLive: true,
      }), result => {
        const endpoint = state.localAgent?.a2a
        if (endpoint && protocol === 'A2A' && result && typeof result === 'object' && !Array.isArray(result)) {
          setLocalA2aResult(result.status === 'PASSED' && result.body !== undefined
            ? { endpoint, operation: operation.operationId, body: result.body } : undefined)
        }
      }),
    } : undefined}
    downloadReview={state.demo || sandboxExportReason ? undefined : () => { void run(() => studioRequest('/configuration'), downloadConfiguration) }} />

  if (inspection && operation) return <main className="workspace workspace-inspection" id="main-content">
    <ErrorNotice message={error} /><StudioInspection state={state} operation={operation} agentName={agent.name} busy={busy}
      selectOperation={setTestOperation} inspect={inspect} mode={connection.mode} editConfiguration={() => navigate(3)}
      localA2aResponse={localA2aResult?.endpoint === state.localAgent?.a2a && localA2aResult?.operation === operation.operationId
        ? localA2aResult.body : undefined}
      deployment={deployment} playground={check} />
  </main>

  return <main className="workspace" id="main-content">
    {stage > 0 && <nav className="stage-nav" aria-label="Setup steps"><ol>{steps.map((step, index) => <li key={step.name}>
      <button className="stage-button" type="button" aria-current={index === stage ? 'step' : undefined} aria-label={step.name}
        disabled={index > furthest || busy} onClick={() => navigate(index)}>
        <span className="stage-dot"><StudioIcon name={index < stage ? 'check' : step.icon} /></span><span>{step.name}</span></button>
    </li>)}</ol><div className="mobile-progress"><span>Step {stage + 1} of 5</span><strong>{steps[stage].name}</strong>
      <progress value={stage + 1} max={5} aria-label="Setup progress" /></div></nav>}
    <section ref={panel} className="work-panel" aria-labelledby="stage-title" aria-busy={busy}>
      <header className="stage-header"><h1 id="stage-title" tabIndex={-1} ref={title}>{steps[stage].title}</h1>
        {steps[stage].help && <p>{steps[stage].help}</p>}</header>
      {stage !== 0 && <ErrorNotice message={error} />}
      {stage === 0 && <ImportStep state={state} checkout={checkout} source={state.source} approvedSources={state.approvedSources} busy={busy} error={error}
        test={id => {
          if (id) {
            setConnectionOperationId(id)
            setSelected([id])
            setSafeReadConfirmed(false)
          }
          advance(1)
        }} loadDemo={() => { void run(() => post<StudioState>('/demo', {}), replace) }}
        importFile={file => { void run(async () => post<StudioState>('/import', { filename: file.name, source: await file.text() }), replace) }}
        importUrl={url => { void run(() => post<StudioState>('/import', { url }), replace) }} />}
      {stage === 1 && <ConnectionStep operation={connectionOperation} draft={connectionDraft} busy={busy}
        operations={connectionOperations} selectOperation={selectConnectionOperation}
        mockAvailable={state.operations.some(reviewable)}
        connection={connection} changeConnection={update => { setConnection(value => ({ ...value, ...update })); changed() }}
        change={update => { if (connectionOperation) changeDraft(connectionOperation, update) }}
        checkConnection={checkConnection} connectionStatus={connectionStatus} liveAvailable={!state.demo}
        credentialStates={connectionOperation && (!sandboxPostCandidate(connectionOperation) || state.wizard?.serverUrl === connectionDraft?.serverUrl)
          ? state.credentialStatus?.[connectionOperation.operationId] : undefined}
        saveCredential={connectionOperation ? (scheme, value) => saveCredential(connectionOperation, scheme, value) : undefined}
        next={() => saveConnection(2)} previous={() => navigate(0)} />}
      {stage === 2 && <AgentStep agent={agent} busy={busy} changeAgent={update => { setAgent(value => ({ ...value, ...update })); changed() }}
        next={() => { void run(async () => { await flushInvalidations(); return post<StudioState>('/wizard', { agentName: agent.name.trim(), protocols: agent.protocols }) }, value => {
          setState(value); advance(3)
        }) }} previous={() => navigate(1)} />}
      {stage === 3 && <SecurityStep state={state} selected={selectedCandidates} drafts={Object.fromEntries(reviewCandidates.map(item => [item.operationId, draftFor(item, true)]))}
        select={value => { setSelected(value); changed() }} changeReview={(id, update) => {
          const item = state.operations.find(candidate => candidate.operationId === id)
          if (item) changeDraft(item, update)
        }} safeReadConfirmed={safeReadConfirmed} setSafeReadConfirmed={value => { setSafeReadConfirmed(value); changed() }}
        excluded={excluded} setExcluded={value => { setExcluded(value); changed() }} mode={connection.mode}
        busy={busy} next={approve} previous={() => navigate(2)} />}
      {stage === 4 && check}
    </section>
    {state.source && <div className="workspace-footer"><button type="button" className="button quiet" disabled={busy} onClick={() => {
      if (window.confirm('Reset Studio? This clears your review and temporary credentials.')) void run(() => post<StudioState>('/reset', {}), replace)
    }}><StudioIcon name="reset" />Start over</button></div>}
  </main>
}

function agentSettings(state: StudioState): AgentSettings {
  return { name: state.wizard?.agentName || state.source?.title || '', version: state.source?.version || '', protocols: state.wizard?.protocols ?? ['A2A', 'MCP'] }
}

function connectionSettings(state: StudioState): ConnectionSettings {
  return { mode: state.wizard?.mode ?? 'MOCK', environment: state.wizard?.environment || 'sandbox',
    destinationConfirmed: state.wizard?.destinationConfirmed ?? false, productionConfirmed: state.wizard?.productionConfirmed ?? false }
}

function packageSettings(state: StudioState, access: AccessSettings) {
  const tokenRoutes = new Map<string, string[]>()
  const oauthClients: Record<string, { issuer: string; endpoint: string; clientId: string }> = {}
  const operations = Object.fromEntries(Object.entries(state.reviews).map(([id, review]) => {
    const operation = state.operations.find(item => item.operationId === id)
    const credentials = Object.fromEntries(review.credentials.map(scheme => {
      const profile = operation?.oauthClients?.[scheme]
      if (profile) {
        oauthClients[scheme] = { issuer: profile.issuer, endpoint: profile.tokenUrl, clientId: profile.clientId }
        tokenRoutes.set(profile.tokenUrl, profile.peers ?? [])
      }
      return [scheme, access.credentialRefs[`${id}:${scheme}`].trim().replace(/^file:\/run\/secrets\//, 'file:')]
    }))
    return [id, { subjects: access.subjects.split(/\s*[,\n]\s*/).map(value => value.trim()).filter(Boolean),
      serviceIdentity: access.serviceIdentity.trim(), peers: review.peers, credentials }]
  }))
  return { version: 1, publicOrigin: access.publicOrigin.trim().replace(/\/$/, ''), issuer: access.issuer.trim(), publicKeyPem: access.publicKeyPem.trim(),
    runtimeImage: access.runtimeImage.trim(), requiredMcpScopes: [], oauthClients,
    tokenRoutes: [...tokenRoutes].map(([address, peers]) => ({ address, peers })), operations }
}

const mount = document.getElementById('root')
if (mount) createRoot(mount).render(<App />)
