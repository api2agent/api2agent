import { useEffect, useEffectEvent, useRef, useState } from 'react'
import { downloadExamples, StudioConnectionError, StudioError, studioRequest } from './api'
import type { ProjectOrder, ProjectReceipt } from './api'
import { checkoutChannel, validCheckoutSession } from './checkout-channel'
import { additionalLanguages, primaryLanguages } from './quick-code'
import type { SourceSummary } from './wizard-fields'

export const checkoutLanguages = { ...primaryLanguages, ...additionalLanguages }
type SavedOrder = { order: ProjectOrder; receipt?: ProjectReceipt; refund?: 'pending' | 'failed'; downloaded?: boolean; downloadsRemaining?: number }
const refundErrors = ['REFUND_PENDING', 'REFUND_RETRY', 'REFUND_FAILED']
const retryableErrors = ['PAYMENT_REQUIRED', 'PAYMENT_UNAVAILABLE', 'SESSION_BUSY', 'STUDIO_BUSY', 'CHECKOUT_BUSY']

function readOrders(key: string, operations: string[]): SavedOrder[] {
  if (!key) return []
  try {
    const records = JSON.parse(sessionStorage.getItem(key) ?? '[]') as SavedOrder[]
    return records.filter(saved => saved?.order && ['A2A', 'MCP'].includes(saved.order.protocol)
      && Object.hasOwn(checkoutLanguages, saved.order.language)
      && Array.isArray(saved.order.operations) && saved.order.operations.length
      && saved.order.operations.every(operation => operations.includes(operation))
      && /^[a-f0-9]{32}$/.test(saved.order.orderToken) && (!saved.receipt
        || validCheckoutSession(saved.receipt.sessionId) && saved.receipt.url.startsWith('https://checkout.stripe.com/')))
  } catch {
    return []
  }
}

async function downloadPaidProject(order: ProjectOrder, receipt: ProjectReceipt, csrf: string, automatic: boolean) {
  const delays = automatic ? [0, 500, 1000, 2000] : [0]
  for (const delay of delays) {
    if (delay) await new Promise(resolve => window.setTimeout(resolve, delay))
    try {
      return await downloadExamples(order, receipt, csrf)
    } catch (error) {
      const retryable = error instanceof StudioConnectionError
        || error instanceof StudioError && retryableErrors.includes(error.code)
      if (!retryable || delay === delays.at(-1)) throw error
    }
  }
}

export function useProjectCheckout(csrf: string, source: SourceSummary | undefined, showExport: () => void) {
  const key = source ? 'api2agent.project-order.' + source.sha256 + source.label : ''
  const operations = source?.examples?.mappings.map(item => item.operation) ?? []
  const [records, setRecords] = useState(() => ({ key, orders: readOrders(key, operations) }))
  const orders = records.key === key ? records.orders : readOrders(key, operations)
  const [working, setWorking] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const running = useRef(false)
  const popups = useRef(new Map<string, Window>())
  const attempted = useRef(new Set<string>())

  function updateOrder(orderToken: string, replacement?: SavedOrder) {
    const next = readOrders(key, operations).filter(item => item.order.orderToken !== orderToken)
    if (replacement) next.push(replacement)
    sessionStorage.setItem(key, JSON.stringify(next))
    setRecords({ key, orders: next })
  }

  function startWork() {
    running.current = true
    setWorking(true)
    setError('')
    setMessage('')
  }

  function finishWork() {
    running.current = false
    setWorking(false)
  }

  async function start(order: ProjectOrder) {
    if (!key || running.current) return
    const tab = window.open('about:blank', '_blank')
    if (tab) tab.opener = null
    startWork()
    try {
      updateOrder(order.orderToken, { order })
      const receipt = await studioRequest<ProjectReceipt>('/project-checkout', { method: 'POST', csrf, body: order })
      updateOrder(order.orderToken, { order, receipt })
      if (tab && !tab.closed) {
        popups.current.set(receipt.sessionId, tab)
        tab.location.replace(receipt.url)
      }
    } catch (failure) {
      tab?.close()
      setError((failure as Error).message)
    } finally {
      finishWork()
    }
  }

  async function download(saved: SavedOrder, automatic = false): Promise<boolean> {
    const { order, receipt } = saved
    if (!key || !receipt || saved.downloadsRemaining === 0 || running.current) return false
    startWork()
    try {
      const downloadsRemaining = await downloadPaidProject(order, receipt, csrf, automatic)
      updateOrder(order.orderToken, { ...saved, downloaded: true, downloadsRemaining })
      setMessage('Payment verified. Your download has started.')
      return true
    } catch (failure) {
      setError((failure as Error).message)
      if (!(failure instanceof StudioError)) return false
      if (failure.code === 'DOWNLOAD_LIMIT_REACHED') {
        updateOrder(order.orderToken, { ...saved, downloaded: true, downloadsRemaining: 0 })
        return true
      }
      if (failure.code === 'CHECKOUT_EXPIRED' || failure.code === 'CHECKOUT_REFUNDED') {
        updateOrder(order.orderToken)
        return failure.code === 'CHECKOUT_REFUNDED'
      }
      if (refundErrors.includes(failure.code)) {
        updateOrder(order.orderToken, { ...saved, refund: failure.code === 'REFUND_FAILED' ? 'failed' : 'pending' })
        return true
      }
      return false
    } finally {
      finishWork()
    }
  }

  const paymentReturned = useEffectEvent(async (sessionId: string, acknowledge: () => void) => {
    const saved = readOrders(key, operations).find(item => item.receipt?.sessionId === sessionId)
    if (!saved) return
    if (!saved.downloaded) {
      if (attempted.current.has(sessionId) || running.current) return
      attempted.current.add(sessionId)
      showExport()
      if (!await download(saved, true)) return
    }
    acknowledge()
    popups.current.get(sessionId)?.close()
    popups.current.delete(sessionId)
    window.focus()
  })

  useEffect(() => {
    if (typeof BroadcastChannel === 'undefined') return
    const channel = new BroadcastChannel(checkoutChannel)
    let active = true
    channel.addEventListener('message', ({ data }) => {
      if (data?.type !== 'payment-returned' || !validCheckoutSession(data.sessionId)) return
      const sessionId = data.sessionId
      void paymentReturned(sessionId, () => { if (active) channel.postMessage({ type: 'download-handled', sessionId }) })
    })
    return () => { active = false; channel.close() }
  }, [])

  return { orders, start, download, working, message, error }
}

export type ProjectCheckout = ReturnType<typeof useProjectCheckout>
