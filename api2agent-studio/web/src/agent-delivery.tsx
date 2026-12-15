import { useId, useState } from 'react'
import type { ReactNode } from 'react'
import { a2aClient, productionA2a } from './a2a-client'
import { downloadA2aClient } from './api'
import { LocalAgentPanel } from './local-agent'
import type { LocalAgentActions } from './local-agent'
import { buildArguments, pathArguments } from './model'
import type { Arguments, Operation, Review, StudioState } from './model'
import { StudioIcon } from './studio-icons'
import type { AccessSettings } from './wizard-fields'

export function AgentDelivery({ operation, review, local, busy, deployment, origin }: {
  operation: Operation; review: Review; local?: LocalAgentActions; busy: boolean; deployment: ReactNode; origin: string
}) {
  const heading = useId()
  const approvedArguments = () => buildArguments(operation, pathArguments(operation, review.serverUrl, review.resourcePath),
    review.argumentProfile)
  const a2a = review.liveAllowed && review.peers.length > 0 && !review.sandboxPost && review.protocols.includes('A2A')
  const published = a2a ? productionA2a(origin) : undefined
  const localA2a = local?.addresses?.a2a
  return <section className="agent-delivery" aria-labelledby={heading}>
    <h2 id={heading}>Your agent</h2>
    <ol className="delivery-flow" aria-label="REST to agent mapping">
      <li><StudioIcon name="file" /><span><small>REST API</small><code>{operation.method} {review.resourcePath}</code></span></li>
      <li><StudioIcon name="a2a" /><span><small>{review.protocols.join(' + ')} agent</small><code>{operation.operationId}</code></span></li>
      <li><StudioIcon name="plug" /><span><small>Consumer</small><strong>Client or agent</strong></span></li>
    </ol>
    <div className="delivery-grid">
      {local?.canDownload && <section className="delivery-option">
        <h3><StudioIcon name="play" /> Test on your computer</h3>
        <p>Open the downloaded agent to run the reviewed calls.</p>
        <button className="button secondary" type="button" disabled={busy} onClick={local.download}>
          <StudioIcon name="download" />Download agent
        </button>
      </section>}
      {(local || a2a) && <section className="delivery-option">
        <h3><StudioIcon name="link" /> Connect a client</h3>
        {local && <LocalAgentPanel local={local} busy={busy} path={review.resourcePath} argumentsFor={approvedArguments} />}
        {a2a && localA2a && <ClientSample key={localA2a} endpoint={localA2a} operation={operation.operationId}
          argumentsFor={approvedArguments} local />}
        {published && <details className="section-details"><summary>After deployment</summary>
          <dl className="trace"><div><dt>Agent Card URL</dt><dd><code>{published.agentCard}</code></dd></div></dl>
          <ClientSample key={published.a2a} endpoint={published.a2a} operation={operation.operationId} argumentsFor={approvedArguments} />
        </details>}
        {!local && !published && <p>Set the public HTTPS origin in Deployment settings.</p>}
      </section>}
      <section className="delivery-option">
        <h3><StudioIcon name="box" /> Deploy</h3>
        {deployment}
      </section>
    </div>
  </section>
}

function ClientSample({ endpoint, operation, argumentsFor, local = false }: {
  endpoint: string; operation: string; argumentsFor: () => Arguments; local?: boolean
}) {
  const [notice, setNotice] = useState('')
  const [source, setSource] = useState('')
  function prepare() {
    try {
      const sample = a2aClient(endpoint, operation, argumentsFor(), local)
      setSource(sample)
      return sample
    } catch (failure) {
      setNotice((failure as Error).message)
      return undefined
    }
  }
  async function copy() {
    const sample = prepare()
    if (!sample) return
    try {
      await navigator.clipboard.writeText(sample)
      setNotice('Copied.')
    } catch {
      setNotice('Copy the script from the example below.')
    }
  }
  return <div className="client-sample">
    <small>{local ? 'Use the temporary connection with the script.' : 'Run the script with an A2A_TOKEN for this agent.'}</small>
    <button className="button secondary" type="button" onClick={() => { void copy() }}>Copy A2A call</button>
    <button className="button quiet" type="button" onClick={() => {
      const sample = prepare()
      if (sample) downloadA2aClient(sample)
    }}>Download script</button>
    {notice && <small role="status">{notice}</small>}
    {source && <details className="section-details"><summary>Node.js example</summary>
      <p>{local ? 'Save the temporary connection alongside the script.' : 'Set A2A_TOKEN to a token for the deployed agent.'}</p>
      <code>node call-a2a.mjs</code>
      <pre><code>{source}</code></pre>
    </details>}
  </div>
}

export function DeploymentControls({ state, settings, change, reason, label, download, busy, configure }: {
  state: StudioState; settings: AccessSettings; change: (update: Partial<AccessSettings>) => void
  reason: string; label: string; download: () => void; busy: boolean; configure: boolean
}) {
  const id = useId()
  const fields = [
    ['publicOrigin', 'Public HTTPS origin', 'https://agent.example'],
    ['issuer', 'Trusted issuer', 'https://login.example/realms/agents'],
    ['subjects', 'Authorized caller subjects', 'my-agent-client'],
  ] as const
  function input(field: 'publicOrigin' | 'issuer' | 'subjects' | 'runtimeImage' | 'serviceIdentity', name: string, placeholder: string) {
    return <div className="field" key={field}><label htmlFor={`${id}-${field}`}>{name}</label>
      <input id={`${id}-${field}`} type={field === 'publicOrigin' || field === 'issuer' ? 'url' : 'text'}
        value={settings[field]} placeholder={placeholder} autoComplete="off"
        onChange={event => change({ [field]: event.target.value })} /></div>
  }
  return <div className="deployment-controls">
    <button className="button primary" type="button" disabled={busy || !!reason} onClick={download}>
      <StudioIcon name="download" />{label}
    </button>
    {reason && <p className="muted">{reason}</p>}
    {!reason && label === 'Export deployment template' && <p>{state.wizard?.mode === 'LIVE'
      ? 'Live verification is pending. Follow the template README to complete setup.'
      : 'Verified with synthetic responses only.'}</p>}
    {configure && <details className="section-details"><summary>Deployment settings</summary>
      <fieldset className="plain-fieldset deployment-fields" disabled={busy}><legend className="sr-only">Protected service</legend>
        {fields.map(([field, name, placeholder]) => input(field, name, placeholder))}
        <div className="field"><label htmlFor={`${id}-key`}>RSA public key</label>
          <textarea id={`${id}-key`} rows={3} value={settings.publicKeyPem} spellCheck={false}
            onChange={event => change({ publicKeyPem: event.target.value })} /></div>
        {Object.entries(state.reviews).flatMap(([operation, review]) => review.credentials.map(scheme => {
          const key = `${operation}:${scheme}`
          return <div className="field" key={key}><label htmlFor={`${id}-${key}`}>{operation} {scheme} file reference</label>
            <input id={`${id}-${key}`} value={settings.credentialRefs[key] ?? ''} placeholder="file:upstream_key"
              onChange={event => change({ credentialRefs: { ...settings.credentialRefs, [key]: event.target.value } })}
              autoComplete="off" /></div>
        }))}
        {!state.runtimeImage && input('runtimeImage', 'Pinned runtime image', 'registry.example/team/api2agent@sha256:…')}
        <details className="section-details"><summary>Runtime and identity</summary>
          {state.runtimeImage && input('runtimeImage', 'Pinned runtime image', '')}
          {input('serviceIdentity', 'Upstream service identity', '')}
        </details>
      </fieldset>
    </details>}
  </div>
}
