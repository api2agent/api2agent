import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { downloadConfiguration, downloadDeployment, StudioError, studioRequest, takeBootstrap } from './api'
import { ErrorNotice } from './controls'
import { StudioInspection } from './inspection'
import { fieldKey, knownPeers, newDraft, parameterSchema, responseFields, reviewPayload, reviewable } from './model'
import type { Arguments, Discovery, Mode, Operation, ReportEntry, ReviewDraft, StudioState } from './model'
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

const initialAccess: AccessSettings = {
  kind: 'local', publicOrigin: '', issuer: '', publicKeyPem: '', runtimeImage: '', subjects: '', serviceIdentity: '', credentialRefs: {},
}

function Header({ connected, busy, mode, signOut }: { connected: boolean; busy: boolean; mode?: Mode; signOut: () => void }) {
  return <header className="masthead"><div className="masthead-inner">
    <div className="brand"><span className="brand-mark"><StudioIcon name="a2a" /></span><span>API2Agent <span className="brand-product">Studio</span></span></div>
    {connected && <div className="session-actions">
      {mode && <span className={`mode-chip mode-${mode.toLowerCase()}`}><StudioIcon name={mode === 'MOCK' ? 'box' : 'plug'} />{mode === 'MOCK' ? 'Mock' : 'Live'}</span>}
      <button className="button quiet" type="button" disabled={busy} onClick={signOut}>Sign out</button>
    </div>}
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
        setState(bootstrap ? await studioRequest('/session', { method: 'POST', body: { bootstrap } }) : await studioRequest('/state'))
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
        <span className="source-symbol"><StudioIcon name="lock" /></span><h1>Open your local Studio</h1>
        <p>Start Studio from your terminal to open a browser session.</p><ErrorNotice message={error} />
      </section></main>}
  </>
}

function Wizard({ state, setState, busy, error, run, setError, showMode }: {
  state: StudioState; setState: (value: StudioState) => void; busy: boolean; error: string; run: Runner;
  setError: (value: string) => void; showMode: (mode?: Mode) => void;
}) {
  const [stage, setStage] = useState(0)
  const [furthest, setFurthest] = useState(Object.keys(state.reviews).length ? 4 : 0)
  const [drafts, setDrafts] = useState<Record<string, ReviewDraft>>({})
  const [selected, setSelected] = useState(Object.keys(state.reviews))
  const [safeReadConfirmed, setSafeReadConfirmed] = useState(!!selected.length)
  const [excluded, setExcluded] = useState(!!selected.length)
  const [agent, setAgent] = useState<AgentSettings>(() => agentSettings(state))
  const [connection, setConnection] = useState<ConnectionSettings>(() => connectionSettings(state))
  const [access, setAccess] = useState(initialAccess)
  const [testOperation, setTestOperation] = useState('')
  const [inspection, setInspection] = useState(false)
  const [connectionStatus, setConnectionStatus] = useState<{ ok: boolean; message: string }>()
  const title = useRef<HTMLHeadingElement>(null)
  const panel = useRef<HTMLElement>(null)
  const focus = useRef(false)
  const pendingInvalidations = useRef(new Set<string | undefined>())
  const invalidation = useRef<Promise<void> | undefined>(undefined)
  const connectionOperation = state.operations.find(operation => state.demo && operation.operationId === 'getProduct')
    ?? state.operations.find(operation => reviewable(operation) && (!!state.wizard?.serverUrl && operation.serverOptions.includes(state.wizard.serverUrl)))
    ?? state.operations.find(reviewable)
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

  function post<T>(path: string, body: unknown) {
    return studioRequest<T>(path, { method: 'POST', csrf: state.csrf, body })
  }

  function draftFor(item: Operation): ReviewDraft {
    const review = state.reviews[item.operationId]
    const value = drafts[item.operationId] ?? newDraft(item, state.demo, review)
    if (connection.mode === 'LIVE') {
      const serverUrl = value.serverUrl || state.wizard?.serverUrl || ''
      return { ...value, serverUrl, peers: knownPeers(item, serverUrl).join('\n'), liveAllowed: true, protocols: agent.protocols }
    }
    const serverUrl = value.serverUrl || item.serverOptions[0] || 'https://mock.invalid'
    const alternative = value.securityAlternative || (item.security.alternatives.length ? '0' : '')
    const anonymous = !item.security.alternatives.length || !Object.keys(item.security.alternatives[Number(alternative)] ?? {}).length
    const availableOutput = state.demo ? responseFields(item) : []
    const defaultOutput = (availableOutput.find(field => field.pointer === '/id') ?? availableOutput[0])?.pointer ?? ''
    return { ...value, serverUrl, securityAlternative: alternative, liveAllowed: false, peers: '',
      confirmedNoAuthentication: anonymous, protocols: agent.protocols,
      resourcePath: value.resourcePath || mockPath(item, serverUrl), outputPointers: review || drafts[item.operationId]?.outputPointers !== undefined
        ? value.outputPointers : defaultOutput,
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
      for (const operation of queue) {
        await post('/invalidate-results', operation ? { operation } : {})
        queue.delete(operation)
      }
    })().finally(() => {
      if (invalidation.current === request) invalidation.current = undefined
    })
    invalidation.current = request
    return request
  }

  function changed(item?: string, clearPreviousTest = false) {
    setFurthest(value => Math.min(stage, value))
    setConnectionStatus(undefined)
    const hasEvidence = state.report.some(entry => (!item || item === entry.operation) && entry.status !== 'UNTESTED')
    if (hasEvidence) setState({ ...state, report: state.report.map(entry => !item || item === entry.operation
      ? { operation: entry.operation, protocol: entry.protocol, mode: entry.mode, status: 'UNTESTED' } : entry) })
    if (hasEvidence || clearPreviousTest) pendingInvalidations.current.add(item)
    if (hasEvidence && !clearPreviousTest) void flushInvalidations()?.catch(() => {
      setError('Studio could not clear the previous test results. Try again.')
    })
  }

  function replace(next: StudioState) {
    setState(next)
    setDrafts({})
    setSelected([])
    setSafeReadConfirmed(false)
    setExcluded(false)
    setAgent(agentSettings(next))
    setConnection(connectionSettings(next))
    setAccess(initialAccess)
    setConnectionStatus(undefined)
    setFurthest(0)
    setStage(0)
    setInspection(false)
    setTestOperation('')
    pendingInvalidations.current = new Set()
    invalidation.current = undefined
  }

  function changeDraft(item: Operation, update: Partial<ReviewDraft>) {
    setDrafts(previous => ({ ...previous, [item.operationId]: { ...draftFor(item), ...update } }))
    if (stage === 3) setSafeReadConfirmed(false)
    changed()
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
      await post('/secret', { operation: item.operationId, scheme, ...credential, serverUrl: settings.serverUrl.trim(),
        securityAlternative: settings.securityAlternative === '' ? undefined : Number(settings.securityAlternative) })
      return studioRequest<StudioState>('/state')
    }, setState)
    return !!next
  }

  function approve() {
    void run(async () => {
      await flushInvalidations()
      const operations = state.operations.filter(item => selected.includes(item.operationId)).map(item => ({
        ...reviewPayload(item, draftFor(item)), excludedUnsupported: excluded,
      }))
      return post<StudioState>('/reviews', { operations, confirmedRead: safeReadConfirmed })
    }, value => { setState(value); setTestOperation(''); advance(4) })
  }

  const report = state.report.filter(item => item.mode === 'LIVE' && item.status === 'PASSED')
  const livePassed = approved.some(item => state.reviews[item.operationId].protocols.every(protocol =>
    report.some(result => result.operation === item.operationId && result.protocol === protocol)))
  const exportReason = !state.deploymentEnabled ? 'Open Studio from the CLI to export a deployment.'
    : !livePassed ? 'Pass a Live test before exporting.'
    : access.kind !== 'protected' || ![access.publicOrigin, access.issuer, access.publicKeyPem, access.runtimeImage, access.subjects, access.serviceIdentity].every(value => value.trim())
      ? 'Complete Protected service in Security.'
      : approved.some(item => state.reviews[item.operationId].credentials.some(scheme => !access.credentialRefs[`${item.operationId}:${scheme}`]?.startsWith('file:')))
        ? 'Add a mounted file reference for each credential.' : ''
  const inspect = (mode: Mode) => run(async () => {
    await flushInvalidations()
    return post<Discovery>('/inspect', { operation: operation?.operationId, mode })
  })
  const exportPackage = () => { if (!exportReason) void run(async () => {
    await flushInvalidations()
    await downloadDeployment(packageSettings(state, access), state.csrf)
  }) }
  const check = operation && <Verification key={`${operation.operationId}:${connection.mode}`} state={state} operation={operation}
    review={state.reviews[operation.operationId]} busy={busy} mode={connection.mode} agentName={agent.name} selectOperation={setTestOperation}
    inspect={inspect} verify={(protocol, mode, confirmedLive, args: Arguments) => run(async () => {
      await flushInvalidations()
      const result = await post<ReportEntry>('/verify', { operation: operation.operationId, protocol, mode, confirmedLive, arguments: args })
      setState(await studioRequest<StudioState>('/state'))
      return result
    })} previous={() => navigate(3)} openStudio={inspection ? undefined : () => setInspection(true)}
    download={exportPackage} exportReady={!exportReason} exportReason={exportReason}
    invalidateEvidence={clearPreviousTest => changed(operation.operationId, clearPreviousTest)}
    downloadReview={state.demo ? undefined : () => { void run(() => studioRequest('/configuration'), downloadConfiguration) }} />

  if (inspection && operation) return <main className="workspace workspace-inspection" id="main-content">
    <ErrorNotice message={error} /><StudioInspection state={state} operation={operation} agentName={agent.name} busy={busy}
      selectOperation={setTestOperation} inspect={inspect} mode={connection.mode} editConfiguration={() => navigate(3)}
      exportReady={!exportReason} exportReason={exportReason} download={exportPackage} playground={check} />
  </main>

  return <main className="workspace" id="main-content">
    <nav className="stage-nav" aria-label="Setup steps"><ol>{steps.map((step, index) => <li key={step.name}>
      <button className="stage-button" type="button" aria-current={index === stage ? 'step' : undefined} aria-label={step.name}
        disabled={index > furthest || busy} onClick={() => navigate(index)}>
        <span className="stage-dot"><StudioIcon name={index < stage ? 'check' : step.icon} /></span><span>{step.name}</span></button>
    </li>)}</ol><div className="mobile-progress"><span>Step {stage + 1} of 5</span><strong>{steps[stage].name}</strong>
      <progress value={stage + 1} max={5} aria-label="Setup progress" /></div></nav>
    <section ref={panel} className="work-panel" aria-labelledby="stage-title" aria-busy={busy}>
      <header className="stage-header"><h1 id="stage-title" tabIndex={-1} ref={title}>{steps[stage].title}</h1>
        {steps[stage].help && <p>{steps[stage].help}</p>}</header>
      {stage !== 0 && <ErrorNotice message={error} />}
      {stage === 0 && <ImportStep state={state} source={state.source} approvedSources={state.approvedSources} busy={busy} error={error}
        next={() => advance(1)} loadDemo={() => { void run(() => post<StudioState>('/demo', {}), replace) }}
        importFile={file => { void run(async () => post<StudioState>('/import', { filename: file.name, source: await file.text() }), replace) }}
        importUrl={url => { void run(() => post<StudioState>('/import', { url }), replace) }} />}
      {stage === 1 && <ConnectionStep operation={connectionOperation} draft={connectionDraft} busy={busy}
        connection={connection} changeConnection={update => { setConnection(value => ({ ...value, ...update })); changed() }}
        change={update => { if (connectionOperation) changeDraft(connectionOperation, update) }}
        checkConnection={checkConnection} connectionStatus={connectionStatus} liveAvailable={!state.demo}
        credentialStates={connectionOperation ? state.credentialStatus?.[connectionOperation.operationId] : undefined}
        saveCredential={connectionOperation ? (scheme, value) => saveCredential(connectionOperation, scheme, value) : undefined}
        next={() => saveConnection(2)} previous={() => navigate(0)} />}
      {stage === 2 && <AgentStep agent={agent} busy={busy} changeAgent={update => { setAgent(value => ({ ...value, ...update })); changed() }}
        next={() => { void run(async () => { await flushInvalidations(); return post<StudioState>('/wizard', { agentName: agent.name.trim(), protocols: agent.protocols }) }, value => {
          setState(value); advance(3)
        }) }} previous={() => navigate(1)} />}
      {stage === 3 && <SecurityStep state={state} selected={selected} drafts={Object.fromEntries(state.operations.filter(reviewable).map(item => [item.operationId, draftFor(item)]))}
        select={value => { setSelected(value); changed() }} changeReview={(id, update) => {
          const item = state.operations.find(candidate => candidate.operationId === id)
          if (item) changeDraft(item, update)
        }} safeReadConfirmed={safeReadConfirmed} setSafeReadConfirmed={value => { setSafeReadConfirmed(value); changed() }}
        excluded={excluded} setExcluded={value => { setExcluded(value); changed() }} access={access}
        changeAccess={update => { setAccess(value => ({ ...value, ...update })); changed() }} mode={connection.mode}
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

function sampleInput(parameter: Operation['parameters'][number]): string {
  const schema = parameterSchema(parameter)
  if (schema.type === 'array') return schema.items.type === 'string' ? '["sample"]' : schema.items.type === 'boolean' ? '[true]' : '[1]'
  const example = schema.enum?.[0] ?? schema.default
  if (example !== undefined) return typeof example === 'string' ? example : JSON.stringify(example)
  return schema.type === 'string' ? 'sample' : schema.type === 'boolean' ? 'true' : String(schema.minimum ?? schema.maximum ?? 1)
}

function mockPath(operation: Operation, server: string): string {
  const base = new URL(server).pathname.replace(/\/$/, '')
  return base + operation.pathTemplate.replace(/\{([^}]+)\}/g, (original, name: string) => {
    const parameter = operation.parameters.find(item => item.location === 'path' && item.name === name)
    if (!parameter) return original
    const value = sampleInput(parameter)
    return parameterSchema(parameter).type === 'array'
      ? (JSON.parse(value) as unknown[]).map(item => encodeURIComponent(String(item))).join(',') : encodeURIComponent(value)
  })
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
  return { version: 1, publicOrigin: access.publicOrigin.trim(), issuer: access.issuer.trim(), publicKeyPem: access.publicKeyPem.trim(),
    runtimeImage: access.runtimeImage.trim(), requiredMcpScopes: [], oauthClients,
    tokenRoutes: [...tokenRoutes].map(([address, peers]) => ({ address, peers })), operations }
}

const mount = document.getElementById('root')
if (mount) createRoot(mount).render(<App />)
