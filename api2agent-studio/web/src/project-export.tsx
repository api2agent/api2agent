import { useId, useState } from 'react'
import { ErrorNotice, Method } from './controls'
import { checkoutLanguages } from './project-checkout'
import type { ProjectCheckout } from './project-checkout'
import type { QuickConversion } from './quick-code'
import { StudioIcon } from './studio-icons'

export function ProjectExport({ checkout, mappings, busy, checkoutEnabled, testable, test }: {
  checkout: ProjectCheckout; mappings: QuickConversion['mappings']; busy: boolean; checkoutEnabled: boolean
  testable: Set<string>; test: (operation: string) => void
}) {
  const id = useId()
  const ids = mappings.map(item => item.operation)
  const { orders, working, message, error } = checkout
  const latest = orders.at(-1)?.order
  const [selected, setSelected] = useState(() => new Set(latest?.operations ?? ids))
  const [protocol, setProtocol] = useState(latest?.protocol ?? 'A2A')
  const [language, setLanguage] = useState(latest?.language ?? 'java')

  const selectedIds = ids.filter(operation => selected.has(operation))
  const saved = orders.find(({ order }) => order.protocol === protocol && order.language === language
    && order.operations.length === selected.size && order.operations.every(operation => selected.has(operation)))
  const receipt = saved?.receipt
  const remaining = saved?.downloadsRemaining
  const exhausted = remaining === 0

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
            {Object.entries(checkoutLanguages).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          </select>
        </div>
      </div>
      <div className="project-checkout">
        {saved && receipt ? <>
          <button className="button primary project-checkout-button" type="button" disabled={exhausted} onClick={() => void checkout.download(saved)}>
            <StudioIcon name="download" /> {exhausted ? 'Download limit reached' : working ? 'Checking with Stripe…' : saved.refund ? 'Check refund status'
              : saved.downloaded ? 'Download project again' : 'Verify payment and download'}
          </button>
          {remaining !== undefined && <p role="status">{exhausted ? 'All 3 downloads used.'
            : remaining === 1 ? '1 download remaining' : `${remaining} downloads remaining`}</p>}
          {!saved.refund && !saved.downloaded && <p><a href={receipt.url} target="_blank" rel="noopener noreferrer">Open Stripe checkout</a>
            {' · '}Your download starts after payment.</p>}
        </> : <>
          <button className="button primary project-checkout-button" type="button" disabled={!selected.size || !checkoutEnabled}
            onClick={() => void checkout.start(saved?.order ?? { protocol, language, operations: selectedIds,
              orderToken: crypto.randomUUID().replaceAll('-', '') })}>
            <StudioIcon name="download" /> {working ? 'Opening Stripe checkout…'
              : `Download project with ${selected.size === ids.length ? 'all' : 'selected'} operations — £5 checkout`}
          </button>
          <p>{checkoutEnabled ? 'Includes 3 downloads for this selection, with an operation index and setup instructions.'
            : 'Checkout is unavailable on this Studio instance.'}</p>
        </>}
      </div>
    </fieldset>
    <ErrorNotice message={error} />
    {message && <p role="status">{message}</p>}
  </section>
}
