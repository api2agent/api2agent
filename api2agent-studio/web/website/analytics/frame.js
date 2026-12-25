const measurement = '__MEASUREMENT__'
const loader = '__GOOGLE_TAG__'
const paths = ['/', '/cli-a2a/', '/cli-mcp/', '/openapi-to-a2a/', '/openapi-to-mcp/']
const sender = location.origin === 'https://api2agents.com' ? 'https://www.api2agents.com' : 'https://api2agents.com'
window.dataLayer = []
function gtag() {
  window.dataLayer.push(arguments)
}

function start(event) {
  if (parent === window || event.source !== parent || !event.ports[0]) return
  if (event.origin !== sender || event.data?.tag !== loader) return
  const { path, client } = event.data
  if (!paths.includes(path) || !/^[0-9a-f-]{36}$/.test(client)) return
  window.removeEventListener('message', start)
  document.body.style.minHeight = '200vh'
  const settings = {
    send_page_view: false, allow_google_signals: false, allow_ad_personalization_signals: false,
    client_id: client, page_location: 'https://api2agents.com' + path, page_referrer: '',
    page_title: path === '/' ? 'API2Agent' : path.split('/')[1],
    cookie_prefix: 'api2agent', cookie_path: '/metrics/', cookie_domain: 'none',
    cookie_expires: 15552000, cookie_update: false, cookie_flags: 'SameSite=Strict;Secure'
  }
  gtag('set', settings)
  gtag('consent', 'default', {
    analytics_storage: 'granted', ad_storage: 'denied', ad_personalization: 'denied', ad_user_data: 'denied'
  })
  gtag('js', new Date())
  gtag('config', measurement, settings)
  gtag('event', 'page_view')
  event.ports[0].onmessage = ({ data }) => gtag('event', data.name, data.fields)
  const script = document.createElement('script')
  script.async = true
  script.src = loader
  document.head.append(script)
}
if (location.hash === '#clear') {
  for (const name of ['api2agent_ga', 'api2agent_ga_' + measurement.slice(2)]) {
    document.cookie = name + '=; Max-Age=0; Path=/metrics/; SameSite=Strict; Secure'
  }
} else {
  window.addEventListener('message', start)
}
