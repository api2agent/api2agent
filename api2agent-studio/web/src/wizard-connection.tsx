import { useId, useState } from 'react'
import { knownPeers, sandboxPostBearer, sandboxPostCandidate, sandboxPostPaths, usesNoAuthentication } from './model'
import type { Mode, Operation, ReviewDraft } from './model'
import { StudioIcon } from './studio-icons'
import { StepFooter } from './wizard-fields'
import type { ConnectionSettings, WizardFormProps } from './wizard-fields'

const environments = ['Sandbox', 'Development', 'Staging', 'Production', 'Custom']
const labels = {
  apiKey: 'API key',
  bearer: 'Bearer token',
  basic: 'Basic authentication',
  clientCredentials: 'OAuth 2.0 — Client Credentials',
} as const

type Scheme = Operation['security']['schemes'][string]
type CredentialStatus = 'TEMPORARY' | 'REFERENCE'
type Credential = { value: string } | { reference: string }

type ProvisionedOperation = Operation & {
  provisionedCredentials?: Record<string, Record<string, string[]>>
  oauthClients?: Record<string, { clientId: string; tokenUrl?: string }>
}

export interface ConnectionStepProps extends WizardFormProps {
  operation?: Operation
  operations: Operation[]
  selectOperation: (operation: string) => void
  draft?: ReviewDraft
  change: (draft: Partial<ReviewDraft>) => void
  connection: ConnectionSettings
  changeConnection: (settings: Partial<ConnectionSettings>) => void
  checkConnection?: () => void
  connectionStatus?: { ok: boolean; message: string }
  credentialStates?: Record<string, CredentialStatus>
  credentialReferences?: string[]
  saveCredential?: (scheme: string, secret: Credential) => Promise<boolean>
  liveAvailable?: boolean
  mockAvailable: boolean
}

function typeName(scheme?: Scheme) {
  return scheme && Object.hasOwn(labels, scheme.type) ? labels[scheme.type as keyof typeof labels] : 'Unsupported authentication'
}

function usableScheme(scheme?: Scheme): boolean {
  return !!scheme && Object.hasOwn(labels, scheme.type)
}

function validHttps(value: string): boolean {
  try {
    const url = new URL(value)
    return url.protocol === 'https:' && !!url.hostname && !url.username && !url.password && !url.search && !url.hash
  } catch {
    return false
  }
}

export function ConnectionStep({ operation, operations, selectOperation, draft, change, connection, changeConnection, busy, next, previous,
  checkConnection, connectionStatus, credentialStates = {}, credentialReferences, saveCredential, liveAvailable = true,
  mockAvailable }: ConnectionStepProps) {
  const baseUrlId = useId()
  const environmentId = useId()
  const authenticationId = useId()
  const operationId = useId()
  const live = connection.mode === 'LIVE'
  const post = !!operation && sandboxPostCandidate(operation)
  const showOperation = operations.length > 1 && operations.some(sandboxPostCandidate)
  const alternatives = operation?.security.alternatives ?? []
  const schemes = operation?.security.schemes ?? {}
  const selectedIndex = draft?.securityAlternative ? Number(draft.securityAlternative) : -1
  const selected = alternatives[selectedIndex]
  const selectedNames = Object.keys(selected ?? {})
  const authorizable = (alternative: Record<string, string[]>, index: number) => post && operation
    ? sandboxPostBearer(operation, index) : Object.keys(alternative).every(name => usableScheme(schemes[name]))
  const validAlternative = !!selected && authorizable(selected, selectedIndex)
  const noAuth = !!operation && !!draft && !post && usesNoAuthentication(operation, draft.securityAlternative)
  const nonHeader = selectedNames.some(name => schemes[name]?.type === 'apiKey' && schemes[name]?.location !== 'header')
  const servers = (post ? operation?.sandboxPostDestinations : operation?.serverOptions) ?? []
  const destination = draft?.serverUrl.trim() ?? ''
  const peers = operation && destination ? knownPeers(operation, destination) : []
  const pending = live && !post && !!destination && !peers.length
  const postDestination = !!operation && connection.environment === 'sandbox' && !!sandboxPostPaths(operation, destination).length
  const canSetCredential = peers.length > 0 && (!post || postDestination && connection.destinationConfirmed)
  const sourceOperation = operation as ProvisionedOperation | undefined
  const choices = [
    { mode: 'MOCK', name: 'Mock', detail: 'Try without connecting to your API', icon: 'box' },
    { mode: 'LIVE', name: 'Live', detail: 'Connect to your API', icon: 'plug' },
  ] as const

  function choose(mode: Mode) {
    changeConnection({ mode, destinationConfirmed: false, productionConfirmed: false })
    change({ liveAllowed: mode === 'LIVE', confirmedNoAuthentication: false, allowNonHeaderApiKeys: false,
      serverUrl: mode === 'LIVE' && draft?.serverUrl === 'https://mock.invalid' ? '' : draft?.serverUrl })
  }

  function changeServer(serverUrl: string) {
    change({ serverUrl, peers: operation ? knownPeers(operation, serverUrl.trim()).join('\n') : '' })
    changeConnection({ destinationConfirmed: false, productionConfirmed: false })
  }

  const connectionReason = !draft || !operation ? 'Import a source with a read operation or a provisioned sandbox POST.'
    : !connection.environment ? 'Choose the API environment.'
    : post && connection.environment !== 'sandbox' ? 'Choose Sandbox to configure this POST.'
    : !validHttps(destination) ? 'Enter the HTTPS address of the API.'
    : post && !postDestination ? 'Choose a destination provisioned for this sandbox POST.'
    : (alternatives.length && !validAlternative) || (!alternatives.length && !noAuth)
      ? 'Choose a supported authentication option.'
    : noAuth && !draft.confirmedNoAuthentication ? 'Confirm that the API does not need credentials.'
    : nonHeader && !draft.allowNonHeaderApiKeys ? 'Review where the API key will be sent.'
    : !connection.destinationConfirmed ? 'Review and confirm the API destination.'
    : !pending && connection.environment.toLowerCase() === 'production' && !connection.productionConfirmed ? 'Confirm testing against production.'
    : undefined
  const credentialReason = live && !pending && !!saveCredential && selectedNames.some(name => !credentialStates[name])
    ? 'Configure the required credentials.' : undefined
  const reason = live ? connectionReason || credentialReason : !mockAvailable ? 'Choose Live to test the provisioned sandbox POST.' : undefined

  return <form className="wizard-form" onSubmit={event => { event.preventDefault(); if (!reason && !busy) next() }}>
    <fieldset className="plain-fieldset wizard-fields" disabled={busy}>
      <fieldset className="plain-fieldset">
        <legend className="form-legend">How do you want to test?</legend>
        <div className="choice-pair">{choices.map(choice => <label key={choice.mode}
          className={`wizard-choice${connection.mode === choice.mode ? ' is-selected' : ''}`}>
          <StudioIcon name={choice.icon} /><span><strong>{choice.name}</strong><small>{choice.detail}</small></span>
          <input type="radio" name="test-mode" checked={connection.mode === choice.mode}
            disabled={choice.mode === 'LIVE' ? !liveAvailable : !mockAvailable} onChange={() => choose(choice.mode)} />
        </label>)}</div>
      </fieldset>
      {!live && mockAvailable && <div className="wizard-inline-status"><StudioIcon name="check" /><strong>Mock — no external connection</strong></div>}
      {!liveAvailable && <small>Import your own API to use Live.</small>}
      {live && draft && operation && <>
        {showOperation && <div className="field"><label htmlFor={operationId}>Operation to configure</label>
          <select id={operationId} value={operation.operationId} onChange={event => selectOperation(event.target.value)}>
            {operations.map(item => <option key={item.operationId} value={item.operationId}>
              {sandboxPostCandidate(item) ? 'Sandbox POST' : item.method} {item.pathTemplate}</option>)}
          </select>
        </div>}
        {post && <div className="wizard-inline-status"><StudioIcon name="lock" /><strong>Sandbox POST · Live only</strong></div>}
        <div className="field"><label htmlFor={environmentId}>API environment</label>
          <select id={environmentId} required value={connection.environment} onChange={event => changeConnection({
            environment: event.target.value, destinationConfirmed: false, productionConfirmed: false,
          })}>
            <option value="" disabled>Choose an environment</option>
            {environments.map(name => <option key={name} value={name.toLowerCase()}>{name}</option>)}
          </select>
        </div>
        <div className="field"><label htmlFor={baseUrlId}>API base URL</label>
          {servers.length ? <select id={baseUrlId} required value={draft.serverUrl} onChange={event => changeServer(event.target.value)}>
            {!draft.serverUrl && <option value="" disabled>Choose an advertised server</option>}
            {servers.map(server => <option key={server} value={server}>{server}</option>)}
          </select> : <input id={baseUrlId} type="url" name="base-url" value={draft.serverUrl} onChange={event => changeServer(event.target.value)}
            required placeholder="https://sandbox.example.com/v1" autoComplete="off" spellCheck={false} />}
          {pending && <small>Live setup is pending. Continue to review operations and export a template. Set the destination peers and credentials before testing.</small>}
        </div>
        <div className="field">
          {alternatives.length > 1 ? <>
            <label htmlFor={authenticationId}>Authentication</label>
            <select id={authenticationId} required value={draft.securityAlternative} onChange={event => change({
              securityAlternative: event.target.value, confirmedNoAuthentication: false, allowNonHeaderApiKeys: false,
            })}>
              <option value="" disabled>Choose an authentication option</option>
              {alternatives.map((choice, index) => <option key={index} value={index} disabled={!authorizable(choice, index)}>
                {Object.keys(choice).map(name => typeName(schemes[name])).join(' + ') || 'No authentication'}{!authorizable(choice, index) ? ' (unavailable)' : ''}
              </option>)}
            </select>
          </> : <div className="wizard-inline-status"><StudioIcon name="key" /><div><strong>Authentication</strong>
            <small>{noAuth ? 'No authentication' : selectedNames.map(name => typeName(schemes[name])).join(' + ') || 'Unsupported authentication'}</small></div></div>}
        </div>
        {noAuth && <label className="check"><input type="checkbox" required checked={draft.confirmedNoAuthentication}
          onChange={event => change({ confirmedNoAuthentication: event.target.checked })} />
          This API does not require credentials</label>}
        {selected && validAlternative && Object.entries(selected).map(([name, scopes]) => {
          const scheme = schemes[name]
          if (!scheme) return null
          const oauth = sourceOperation?.oauthClients?.[name]
          return <div key={`${operation.operationId}/${destination}/${draft.securityAlternative}/${name}`} className="credential-group">
            {selectedNames.length > 1 && <h3>{typeName(scheme)}</h3>}
            {scheme.type === 'apiKey' && <dl className="credential-facts">
              <div><dt>Name</dt><dd>{scheme.name}</dd></div><div><dt>Location</dt><dd>{scheme.location}</dd></div>
            </dl>}
            {scheme.type === 'clientCredentials' && <dl className="credential-facts">
              <div><dt>Token URL</dt><dd>{oauth?.tokenUrl || scheme.tokenUrl}</dd></div>
              <div><dt>Client ID</dt><dd>{oauth?.clientId || 'Set in the local launcher'}</dd></div>
              {scopes.length > 0 && <div><dt>Scopes</dt><dd>{scopes.join(', ')}</dd></div>}
            </dl>}
            {saveCredential && canSetCredential && <CredentialField
              label={scheme.type === 'basic' ? 'Password' : scheme.type === 'bearer' ? 'Access token' : scheme.type === 'clientCredentials' ? 'Client Secret' : 'API key'}
              basic={scheme.type === 'basic'} status={credentialStates[name]} busy={busy}
              references={sourceOperation?.provisionedCredentials?.[destination]?.[name] ?? credentialReferences ?? []}
              save={value => saveCredential(name, value)} />}
          </div>
        })}
        {nonHeader && <label className="check notice notice-warning"><input type="checkbox" required checked={draft.allowNonHeaderApiKeys}
          onChange={event => change({ allowNonHeaderApiKeys: event.target.checked })} />
          I approve the documented query or cookie placement. The upstream may log the API key.</label>}
        <label className="check"><input type="checkbox" required checked={connection.destinationConfirmed}
          onChange={event => changeConnection({ destinationConfirmed: event.target.checked })} />I approve this destination</label>
        {!pending && connection.environment.toLowerCase() === 'production' && <label className="check notice notice-warning">
          <input type="checkbox" required checked={connection.productionConfirmed}
            onChange={event => changeConnection({ productionConfirmed: event.target.checked })} />I authorize testing reviewed reads in production</label>}
        {checkConnection && <div className="wizard-inline-actions"><button className="button secondary" type="button"
          disabled={pending || !!connectionReason || !!credentialReason} onClick={checkConnection}><StudioIcon name="plug" />Check connection</button></div>}
        {connectionStatus && <div className="wizard-inline-status" role={connectionStatus.ok ? 'status' : 'alert'}>
          <StudioIcon name={connectionStatus.ok ? 'check' : 'warning'} /><span>{connectionStatus.message}</span>
        </div>}
        {peers.length > 0 && <details className="section-details"><summary>Advanced settings</summary>
          <dl><div><dt>Approved peer IP addresses</dt><dd>{peers.join(', ')}</dd></div></dl>
        </details>}
      </>}
    </fieldset>
    <StepFooter previous={previous} busy={busy} reason={reason} />
  </form>
}

export function CredentialField({ label, basic = false, status, references, busy, save }: {
  label: string
  basic?: boolean
  status?: CredentialStatus
  references: string[]
  busy: boolean
  save: (credential: Credential) => Promise<boolean>
}) {
  const usernameId = useId()
  const secretId = useId()
  const [username, setUsername] = useState('')
  const [value, setValue] = useState('')
  const [reference, setReference] = useState('')
  const [useReference, setUseReference] = useState(false)
  const [editing, setEditing] = useState(false)

  if (status && !editing) return <div className="wizard-inline-actions">
    <span className="wizard-inline-status"><StudioIcon name="check" /><strong>{label} configured</strong></span>
    <button className="button secondary" type="button" disabled={busy} onClick={() => setEditing(true)}>Replace</button>
  </div>

  const ready = useReference ? references.includes(reference) : !!value.trim() && (!basic || !!username.trim() && !username.includes(':'))
  async function configure() {
    if (!ready) return
    const credential = useReference ? { reference } : { value: basic ? `${username}:${value}` : value }
    const configured = await save(credential)
    setValue('')
    setUsername('')
    if (configured) {
      setReference('')
      setEditing(false)
    }
  }

  return <>
    {useReference ? <div className="field"><label htmlFor={secretId}>{label} reference</label>
      <select id={secretId} value={reference} onChange={event => setReference(event.target.value)}>
        <option value="" disabled>Choose an approved reference</option>
        {references.map(item => <option key={item} value={item}>{item}</option>)}
      </select>
      {!references.length && <small>Provision a file or environment reference in the local launcher.</small>}
    </div> : <>
      {basic && <div className="field"><label htmlFor={usernameId}>Username</label><input id={usernameId} value={username}
        onChange={event => setUsername(event.target.value)} autoComplete="off" spellCheck={false} /></div>}
      <div className="field"><label htmlFor={secretId}>{label}</label><input id={secretId} type="password" value={value}
        onChange={event => setValue(event.target.value)} autoComplete="new-password" spellCheck={false} /></div>
    </>}
    <div className="wizard-inline-actions">
      <button className="button secondary" type="button" onClick={() => {
        setUseReference(!useReference); setValue(''); setUsername(''); setReference('')
      }}>{useReference ? 'Enter temporarily' : 'Use secret reference'}</button>
      <button className="button secondary" type="button" disabled={busy || !ready} onClick={() => { void configure() }}>Set credential</button>
    </div>
  </>
}
