export interface BillingPlan {
  code: string
  name: string
  credits: number
  amountFen: number
}

export interface WalletSummary {
  interviewCredits: number
  totalPurchased: number
  totalConsumed: number
}

export interface BillingOrder {
  orderNo: string
  userId: string
  planCode: string
  planName: string
  amountFen: number
  credits: number
  status: 'PENDING' | 'PAID' | 'CANCELLED' | 'EXPIRED'
  provider: string
  providerTradeNo?: string | null
  paymentInstructions?: string | null
  createdAt: string
  paidAt?: string | null
  expiresAt: string
}

export interface BillingOverview {
  plans: BillingPlan[]
  wallet: WalletSummary
  mockPaymentEnabled: boolean
}

async function request<T>(token: string, path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    ...init,
    headers: {
      Authorization: `Bearer ${token}`,
      ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
      ...init?.headers,
    },
  })
  if (!res.ok) {
    const body = await res.json().catch(() => ({})) as { error?: string }
    const err = new Error(body.error || `请求失败 (${res.status})`) as Error & { status?: number }
    err.status = res.status
    throw err
  }
  return res.json()
}

export function fetchBillingOverview(token: string): Promise<BillingOverview> {
  return request(token, '/api/billing/plans')
}

export function createBillingOrder(token: string, planCode: string): Promise<BillingOrder> {
  return request(token, '/api/billing/orders', {
    method: 'POST',
    body: JSON.stringify({ planCode }),
  })
}

export function fetchBillingOrder(token: string, orderNo: string): Promise<BillingOrder> {
  return request(token, `/api/billing/orders/${encodeURIComponent(orderNo)}`)
}

export function mockPayBillingOrder(token: string, orderNo: string): Promise<BillingOrder> {
  return request(token, `/api/billing/orders/${encodeURIComponent(orderNo)}/mock-pay`, { method: 'POST' })
}