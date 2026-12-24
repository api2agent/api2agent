const measurement = '__MEASUREMENT__'
const paths = ['/', '/cli-a2a/', '/cli-mcp/', '/openapi-to-a2a/', '/openapi-to-mcp/']
window.dataLayer = []
function gtag() {
  window.dataLayer.push(arguments)
}

function start(event) {
  if (parent === window || event.source !== parent || !event.ports[0]) return
  if (!['https://api2agents.com', 'https://www.api2agents.com'].includes(event.origin)) return
  const { path, client } = event.data
  if (!paths.includes(path) || !/^[0-9a-f-]{36}$/.test(client)) return
  window.removeEventListener('message', start)
  gtag('consent', 'default', {
    analytics_storage: 'granted', ad_storage: 'denied', ad_personalization: 'denied', ad_user_data: 'denied'
  })
  gtag('js', new Date())
  gtag('config', measurement, {
    send_page_view: false, allow_google_signals: false, allow_ad_personalization_signals: false,
    client_id: client, page_location: 'https://api2agents.com' + path, page_referrer: '',
    page_title: path === '/' ? 'API2Agent' : path.split('/')[1]
  })
  gtag('event', 'page_view')
  event.ports[0].onmessage = ({ data }) => gtag('event', data.name, data.fields)
  const script = document.createElement('script')
  script.async = true
  script.src = 'https://www.googletagmanager.com/gtag/js?id=' + measurement
  document.head.append(script)
}
window.addEventListener('message', start)
