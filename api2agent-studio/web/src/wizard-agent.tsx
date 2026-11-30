import { useId } from 'react'
import type { Protocol } from './model'
import { StudioIcon } from './studio-icons'
import { StepFooter } from './wizard-fields'
import type { AgentSettings, WizardFormProps } from './wizard-fields'

const choices: { protocol: Protocol; name: string; icon: 'a2a' | 'mcp' }[] = [
  { protocol: 'A2A', name: 'Agent2Agent Protocol', icon: 'a2a' },
  { protocol: 'MCP', name: 'Model Context Protocol', icon: 'mcp' },
]

export interface AgentStepProps extends WizardFormProps {
  agent: AgentSettings
  changeAgent: (settings: Partial<AgentSettings>) => void
}

export function AgentStep({ agent, changeAgent, busy, next, previous }: AgentStepProps) {
  const name = useId()
  const agentId = agent.name.toLowerCase().normalize('NFKD').replace(/[^a-z0-9]+/g, '-').replace(/(^-|-$)/g, '') || 'agent'
  const reason = !agent.name.trim() ? 'Enter an agent name.' : !agent.protocols.length ? 'Select at least one protocol.' : undefined
  return <form className="wizard-form" onSubmit={event => { event.preventDefault(); if (!reason && !busy) next() }}>
    <fieldset className="plain-fieldset wizard-fields" disabled={busy}>
      <div className="field"><label htmlFor={name}>Agent name</label>
        <input id={name} name="agent-name" value={agent.name} onChange={event => changeAgent({ name: event.target.value })}
          required maxLength={80} autoComplete="off" />
      </div>
      <fieldset className="plain-fieldset"><legend className="form-legend">Protocols</legend>
        <div className="choice-pair wizard-protocols">{choices.map(({ protocol, name, icon }) => {
          const selected = agent.protocols.includes(protocol)
          return <label key={protocol} className={`wizard-choice${selected ? ' is-selected' : ''}`}>
            <StudioIcon name={icon} /><span><strong>{protocol}</strong><small>{name}</small></span>
            <input type="checkbox" checked={selected} onChange={event => changeAgent({
              protocols: choices.map(item => item.protocol).filter(item => item === protocol ? event.target.checked : agent.protocols.includes(item)),
            })} />
          </label>
        })}</div>
      </fieldset>
      <div className="wizard-inline-status"><StudioIcon name="check" /><div><strong>Deterministic</strong><small>No LLM required</small></div></div>
      <details className="section-details"><summary>Other modes</summary>
        <ul><li>Intelligent <span className="muted">Not available in this version</span></li>
          <li>Autonomous <span className="muted">Not available in this version</span></li></ul>
      </details>
      <details className="section-details"><summary>Advanced settings</summary>
        <dl><div><dt>Stable ID</dt><dd><code>{agentId}</code></dd></div>
          {agent.version && <div><dt>Version</dt><dd>{agent.version}</dd></div>}</dl>
      </details>
    </fieldset>
    <StepFooter previous={previous} busy={busy} reason={reason} />
  </form>
}
