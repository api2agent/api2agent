import { eventFields } from './policy.mjs'

const tag = document.querySelector('script[data-google-tag]').dataset.googleTag
const key = 'api2agent.analytics.v1'
const receiver = location.origin === 'https://api2agents.com' ? 'https://www.api2agents.com' : 'https://api2agents.com'
const settings = document.querySelector('#analytics-settings')
const banner = document.querySelector('#analytics-consent')
const path = new URL(document.querySelector('link[rel="canonical"]').href).pathname
const lifetime = 180 * 86400000
let frame, port, expiry, activeId

function preference() {
  try {
    const saved = localStorage.getItem(key)
    if (!saved) return
    const choice = JSON.parse(saved)
    if (Number.isSafeInteger(choice?.until) && choice.until > Date.now() && choice.until <= Date.now() + lifetime &&
        (choice.id === false || typeof choice.id === 'string' && /^[0-9a-f-]{36}$/.test(choice.id))) return choice
    localStorage.removeItem(key)
  } catch {}
}

function isolatedFrame() {
  const element = document.createElement('iframe')
  element.inert = true
  element.className = 'analytics-receiver'
  element.title = 'Optional site analytics'
  element.sandbox = 'allow-scripts allow-same-origin'
  element.referrerPolicy = 'no-referrer'
  return element
}

function sync() {
  const choice = preference()
  banner.hidden = Boolean(choice)
  clearTimeout(expiry)
  if (choice) expiry = setTimeout(sync, Math.min(choice.until - Date.now(), 86400000))
  if (choice?.id && choice.id === activeId) return
  const withdrawn = activeId && !choice?.id
  port?.close()
  frame?.remove()
  port = frame = activeId = undefined
  if (withdrawn) {
    const cleanup = isolatedFrame()
    cleanup.src = receiver + '/metrics/#clear'
    cleanup.addEventListener('load', () => cleanup.remove(), { once: true })
    document.body.append(cleanup)
  }
  if (!choice?.id) return

  const channel = new MessageChannel()
  port = channel.port1
  activeId = choice.id
  frame = isolatedFrame()
  frame.addEventListener('load', event => {
    if (event.target === frame && preference()?.id === choice.id) {
      frame.contentWindow.postMessage({ tag, path, client: choice.id }, receiver, [channel.port2])
    }
  }, { once: true })
  frame.src = receiver + '/metrics/'
  document.body.append(frame)
}

function choose(enabled) {
  try {
    localStorage.setItem(key, JSON.stringify({ id: enabled ? crypto.randomUUID() : false, until: Date.now() + lifetime }))
  } catch {
    try { localStorage.removeItem(key) } catch {}
  }
  sync()
  banner.hidden = true
}

function report(name, details) {
  if (!port || preference()?.id !== activeId) return
  const fields = eventFields(name, details)
  if (fields) port.postMessage({ name, fields })
}

settings.addEventListener('click', () => {
  banner.hidden = false
  banner.querySelector('button').focus({ preventScroll: true })
})
banner.querySelector('[data-decline]').addEventListener('click', () => choose(false))
banner.querySelector('[data-accept]').addEventListener('click', () => choose(true))
window.addEventListener('storage', event => { if (!event.key || event.key === key) sync() })
window.addEventListener('pageshow', sync)
window.addEventListener('api2agent:usage', event => report(event.detail?.name, event.detail))
document.addEventListener('click', event => {
  const link = event.target.closest?.('a,button')
  if (link?.matches('.support-button, a.support')) report('donation_clicked')
  if (link?.matches('.consulting-link, .home-footer a[href^="mailto:"]')) report('consulting_clicked')
  if (link?.matches('.home-actions a.pro-button')) report('studio_pro_clicked')
}, true)
sync()
