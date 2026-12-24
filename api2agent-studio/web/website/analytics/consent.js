import { eventFields } from './policy.mjs'

const key = 'api2agent.analytics.v1'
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

function sync() {
  const choice = preference()
  banner.hidden = Boolean(choice)
  clearTimeout(expiry)
  if (choice) expiry = setTimeout(sync, Math.min(choice.until - Date.now(), 86400000))
  if (choice?.id && choice.id === activeId) return
  port?.close()
  frame?.remove()
  port = frame = activeId = undefined
  if (!choice?.id) return

  const channel = new MessageChannel()
  port = channel.port1
  activeId = choice.id
  frame = document.createElement('iframe')
  frame.hidden = true
  frame.title = 'Optional site analytics'
  frame.sandbox = 'allow-scripts'
  frame.referrerPolicy = 'no-referrer'
  frame.addEventListener('load', event => {
    if (event.target === frame && preference()?.id === choice.id) {
      frame.contentWindow.postMessage({ path, client: choice.id }, '*', [channel.port2])
    }
  }, { once: true })
  frame.src = '/metrics/'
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
