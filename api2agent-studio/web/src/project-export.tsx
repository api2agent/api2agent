import { useId, useState } from 'react'
import { downloadExamples, StudioError, studioRequest } from './api'
import type { ProjectOrder, ProjectReceipt } from './api'
import { ErrorNotice, Method } from './controls'
import { additionalLanguages, primaryLanguages } from './quick-code'
import type { QuickConversion } from './quick-code'
import { StudioIcon } from './studio-icons'

const languages = { ...primaryLanguages, ...additionalLanguages }
type SavedOrder = { order: ProjectOrder; receipt?: ProjectReceipt }

function readOrders(key: string, operations: string[]): SavedOrder[] {
  try {
    const records = JSON.parse(sessionStorage.getItem(key) ?? '[]') as SavedOrder[]
    return records.filter(saved => saved?.order && ['A2A', 'MCP'].includes(saved.order.protocol) && Object.hasOwn(languages, saved.order.language)
      && Array.isArray(saved.order.operations) && saved.order.operations.length
      && saved.order.operations.every(operation => operations.includes(operation))
      && /^[a-f0-9]{32}$/.test(saved.order.orderToken) && (!saved.receipt
        || /^cs_(?:test|live)_[A-Za-z0-9]+$/.test(saved.receipt.sessionId) && saved.receipt.url.startsWith('https://checkout.stripe.com/')))
  } catch {
    return []
  }
}

export function ProjectExport({ csrf, sourceKey, mappings, busy, checkoutEnabled, testable, test }: {
  csrf: string; sourceKey: string; mappings: QuickConversion['mappings']; busy: boolean; checkoutEnabled: boolean
  testable: Set<string>; test: (operation: string) => void
}) {
  const id = useId()
  const key = 'api2agent.project-order.' + sourceKey
  const ids = mappings.map(item => item.operation)
  const [orders, setOrders] = useState(() => readOrders(key, ids))
  const latest = orders.at(-1)?.order
  const [selected, setSelected] = useState(() => new Set(latest?.operations ?? ids))
  const [protocol, setProtocol] = useState(latest?.protocol ?? 'A2A')
  const [language, setLanguage] = useState(latest?.language ?? 'java')
  const [working, setWorking] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')

  const selectedIds = ids.filter(operation => selected.has(operation))
  const saved = orders.find(({ order }) => order.protocol === protocol && order.language === language
    && order.operations.length === selected.size && order.operations.every(operation => selected.has(operation)))
  const receipt = saved?.receipt

  function save(value: SavedOrder) {
    const next = [...orders.filter(item => item !== saved), value]
    sessionStorage.setItem(key, JSON.stringify(next))
    setOrders(next)
  }

  async function checkout() {
    setWorking(true)
    setError('')
    setMessage('')
    try {
      const order = saved?.order ?? { protocol, language, operations: selectedIds,
        orderToken: crypto.randomUUID().replaceAll('-', '') }
      save({ order })
      const receipt = await studioRequest<ProjectReceipt>('/project-checkout', { method: 'POST', csrf, body: order })
      save({ order, receipt })
    } catch (failure) {
      setError((failure as Error).message)
    } finally {
      setWorking(false)
    }
  }

  async function download() {
    if (!saved || !receipt) return
    setWorking(true)
    setError('')
    setMessage('')
    try {
      await downloadExamples(saved.order, receipt, csrf)
      setMessage('Payment verified. Your download has started.')
    } catch (failure) {
      setError((failure as Error).message)
      if (failure instanceof StudioError && failure.code === 'CHECKOUT_EXPIRED') {
        const next = orders.filter(item => item !== saved)
        sessionStorage.setItem(key, JSON.stringify(next))
        setOrders(next)
      }
    } finally {
      setWorking(false)
    }
  }

  return <section className="studio-export" aria-labelledby={id + '-title'}>
    <h3 id={id + '-title'}>Select operations to export</h3>
    <fieldset className="plain-fieldset wizard-fields" disabled={busy || working}>
      <div className="wizard-inline-actions">
        <label className="check"><input type="checkbox" checked={selected.size === ids.length}
          onChange={event => setSelected(new Set(event.target.checked ? ids : []))} />Select all operations</label>
        <span role="status">{selected.size} of {ids.length} selected</span>
      </div>
      <ul className="operation-list" aria-label="Exportable operations">
        {mappings.map(item => <li className="operation-row" key={item.operation} data-method={item.method}>
          <label className="operation-choice">
            <input type="checkbox" checked={selected.has(item.operation)} onChange={event => {
              const next = new Set(selected)
              if (event.target.checked) next.add(item.operation)
              else next.delete(item.operation)
              setSelected(next)
            }} />
            <span className="operation-line"><span className="endpoint"><Method method={item.method} /><code>{item.path}</code></span>
              <small className="operation-meta">{item.operation}</small></span>
            {item.requiresSetup && <small className="operation-status">Needs setup</small>}
          </label>
          {testable.has(item.operation) && <button className="button quiet" type="button" onClick={() => test(item.operation)}>
            Test in Studio
          </button>}
        </li>)}
      </ul>
      <div className="test-selectors">
        <div className="field"><label htmlFor={id + '-protocol'}>Export protocol</label>
          <select id={id + '-protocol'} value={protocol} onChange={event => setProtocol(event.target.value)}>
            <option>A2A</option><option>MCP</option>
          </select>
        </div>
        <div className="field"><label htmlFor={id + '-language'}>Export language</label>
          <select id={id + '-language'} value={language} onChange={event => setLanguage(event.target.value)}>
            {Object.entries(languages).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
      </div>
      <p>One £5 payment for the selected bundle. Includes an operation index, setup instructions and configuration templates.</p>
      {!checkoutEnabled && <p>Checkout is unavailable on this Studio instance.</p>}
      <div className="wizard-inline-actions">
        {receipt ? <>
          <a className="button secondary" href={receipt.url} target="_blank" rel="noopener noreferrer">Open Stripe checkout</a>
          <button className="button primary" type="button" onClick={() => void download()}>
            <StudioIcon name="download" /> Verify payment and download
          </button>
        </> : <button className="button primary" type="button" disabled={!selected.size || !checkoutEnabled}
          onClick={() => void checkout()}>Prepare £5 checkout</button>}
      </div>
      {receipt && <small>Keep this tab open. After paying in Stripe, return here to download.</small>}
    </fieldset>
    <ErrorNotice message={error} />
    {message && <p role="status">{message}</p>}
  </section>
}
