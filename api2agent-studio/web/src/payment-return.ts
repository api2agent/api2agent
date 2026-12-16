import { checkoutChannel, validCheckoutSession } from './checkout-channel'
import './studio.css'

const status = document.getElementById('checkout-status')
const sessionId = new URLSearchParams(window.location.search).get('session_id')
const fallback = 'Return to your original Studio Pro tab and select Verify payment and download to retry.'

if (status && window.location.hash === '#payment-cancelled') {
  status.textContent = 'Checkout was cancelled. You can reopen it from Studio Pro.'
}

if (status && window.location.hash === '#payment-complete' && validCheckoutSession(sessionId) && typeof BroadcastChannel !== 'undefined') {
  const channel = new BroadcastChannel(checkoutChannel)
  const notify = () => channel.postMessage({ type: 'payment-returned', sessionId })
  status.textContent = 'Confirming your payment and preparing the download in Studio Pro…'
  const interval = window.setInterval(notify, 1000)
  const fallbackTimer = window.setTimeout(() => {
    window.clearInterval(interval)
    status.textContent = fallback
  }, 15000)

  function cleanup() {
    window.clearInterval(interval)
    window.clearTimeout(fallbackTimer)
    channel.close()
  }

  channel.addEventListener('message', ({ data }) => {
    if (data?.type !== 'download-handled' || data.sessionId !== sessionId) return
    cleanup()
    status.textContent = 'Continue in your original Studio Pro tab.'
    window.close()
  })
  window.addEventListener('pagehide', cleanup, { once: true })
  notify()
}
