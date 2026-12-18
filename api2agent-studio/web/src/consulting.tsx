import { useRef, useState } from 'react'
import { StudioIcon } from './studio-icons'
import './consulting.css'

export const consultingEmail = 'support@api2agents.com'
const services = [
  { name: 'Turnkey integration', description: 'We build, test and deploy the A2A adapter for your API.' },
  { name: 'Forward Deployed Engineer', description: 'An engineer joins your team to build the integration together.' },
]

export function Consulting() {
  const dialog = useRef<HTMLDialogElement>(null)
  const [open, setOpen] = useState(false)

  return <>
    <button className="consulting-link" type="button" aria-haspopup="dialog" onClick={() => {
      setOpen(true)
      dialog.current?.showModal()
    }}>
      <StudioIcon name="chat" /><span>A2A consulting<span className="consulting-audience"> for teams</span></span>
      <StudioIcon name="chevron" />
    </button>
    <dialog ref={dialog} className="quote" aria-labelledby="quote-title" onClose={() => setOpen(false)}>
      <button type="button" className="quote-close" aria-label="Close" onClick={() => dialog.current?.close()}>
        <StudioIcon name="x" />
      </button>
      <h2 id="quote-title">Request an A2A quote</h2>
      <p>Tell us how AI agents should use your API. We’ll review the scope and email you a quote.</p>
      {open && <QuoteRequest />}
    </dialog>
  </>
}

function QuoteRequest() {
  const [service, setService] = useState(services[0])
  const [company, setCompany] = useState('')
  const [goal, setGoal] = useState('')
  const [copied, setCopied] = useState<'idle' | 'copied' | 'manual'>('idle')
  const ready = Boolean(company.trim() && goal.trim())
  const body = [
    'Hello API2Agent,', '',
    `Please send a quote for an A2A integration for ${company.trim()}.`,
    `Service: ${service.name}`, '',
    goal.trim().replaceAll('\n', '\r\n'),
  ].join('\r\n')
  const query = new URLSearchParams({ subject: 'A2A integration quote', body }).toString().replaceAll('+', '%20')

  async function copy() {
    try {
      await navigator.clipboard.writeText(body)
      setCopied('copied')
    } catch {
      setCopied('manual')
    }
  }

  return <form autoComplete="off" onChange={() => setCopied('idle')} onSubmit={event => event.preventDefault()}>
    <fieldset>
      <legend>How would you like to work with us?</legend>
      {services.map(option => <label key={option.name} className="quote-service">
        <input type="radio" name="service" checked={option === service} onChange={() => setService(option)} />
        <span><strong>{option.name}</strong>{option.description}</span>
      </label>)}
    </fieldset>
    <label>Company
      <input required maxLength={80} value={company} onChange={event => setCompany(event.target.value)} />
    </label>
    <label>What should agents be able to do?
      <textarea required maxLength={480} rows={3} value={goal} aria-describedby="quote-privacy"
        placeholder="For example, check order status and arrange returns through our existing API."
        onChange={event => setGoal(event.target.value)} />
    </label>
    <small id="quote-privacy">Leave out credentials, API files and customer data.</small>
    <div className="quote-actions">
      <a aria-disabled={!ready} href={ready ? `mailto:${consultingEmail}?${query}` : undefined}>
        <StudioIcon name="mail" />Open email draft
      </a>
      <button type="button" disabled={!ready} onClick={() => void copy()}>
        <StudioIcon name={copied === 'copied' ? 'check' : 'copy'} />Copy request
      </button>
    </div>
    <p role="status">{copied === 'copied' ? 'Request copied. Paste it into an email to ' :
      copied === 'manual' ? 'Copy the text below and email it to ' : 'Review and send your email to '}
      <strong>{consultingEmail}</strong>
    </p>
    {copied === 'manual' && <textarea readOnly aria-label="Request to copy" rows={6} value={body} onFocus={event => event.target.select()} />}
  </form>
}
