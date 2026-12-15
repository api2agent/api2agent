import type { Mode, Protocol } from './model'
import type { QuickConversion } from './quick-code'

export interface SourceSummary {
  title: string
  version: string
  openApiVersion: string
  label: string
  sha256: string
  kind: 'FILE' | 'URL' | 'DEMO'
  examples?: Pick<QuickConversion, 'mappings' | 'excluded'>
  counts: { discovered: number; supported: number; requiresConfiguration: number; unsupported: number }
}

export interface ConnectionSettings {
  mode: Mode
  environment: string
  destinationConfirmed: boolean
  productionConfirmed: boolean
}

export interface AgentSettings {
  name: string
  version: string
  protocols: Protocol[]
}

export interface AccessSettings {
  publicOrigin: string
  issuer: string
  publicKeyPem: string
  runtimeImage: string
  subjects: string
  serviceIdentity: string
  credentialRefs: Record<string, string>
}

export interface WizardFormProps {
  busy: boolean
  next: () => void
  previous: () => void
}

export function StepFooter({ previous, busy, reason, label = 'Continue' }: {
  previous?: () => void
  busy: boolean
  reason?: string
  label?: string
}) {
  return <div className="wizard-footer">
    {reason && <p className="muted wizard-next-reason" role="status">{reason}</p>}
    <div className="step-actions wizard-actions">
      {previous && <button className="button secondary" type="button" disabled={busy} onClick={previous}>Back</button>}
      <button className="button primary" disabled={busy || !!reason}>{label}</button>
    </div>
  </div>
}
