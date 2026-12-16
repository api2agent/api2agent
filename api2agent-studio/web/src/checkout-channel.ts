export const checkoutChannel = 'api2agent.project-checkout'

export function validCheckoutSession(value: unknown): value is string {
  return typeof value === 'string' && /^cs_(?:test|live)_[A-Za-z0-9]{1,240}$/.test(value)
}
