import { useCallback, useEffect, useState } from 'react'
import {
  createBillingOrder,
  fetchBillingOrder,
  fetchBillingOverview,
  mockPayBillingOrder,
  type BillingOrder,
  type BillingOverview,
} from '../api/billing'
import { useAuthStore } from '../store/authStore'

function money(fen: number): string {
  return `¥${(fen / 100).toFixed(2)}`
}

function statusText(status: BillingOrder['status']): string {
  if (status === 'PAID') return '已支付'
  if (status === 'PENDING') return '待支付'
  if (status === 'EXPIRED') return '已过期'
  return '已取消'
}

export function BillingPage() {
  const token = useAuthStore((s) => s.token)
  const logout = useAuthStore((s) => s.logout)
  const [overview, setOverview] = useState<BillingOverview | null>(null)
  const [order, setOrder] = useState<BillingOrder | null>(null)
  const [loading, setLoading] = useState(false)
  const [paying, setPaying] = useState(false)
  const [error, setError] = useState('')

  const load = useCallback(async () => {
    if (!token) return
    setError('')
    try {
      setOverview(await fetchBillingOverview(token))
    } catch (e) {
      const err = e as Error & { status?: number }
      if (err.status === 401) { logout(); return }
      setError(err.message || '加载套餐失败')
    }
  }, [token, logout])

  useEffect(() => {
    const timer = window.setTimeout(() => { void load() }, 0)
    return () => window.clearTimeout(timer)
  }, [load])

  const buy = async (planCode: string) => {
    if (!token) return
    setLoading(true)
    setError('')
    try {
      setOrder(await createBillingOrder(token, planCode))
    } catch (e) {
      setError((e as Error).message || '创建订单失败')
    } finally {
      setLoading(false)
    }
  }

  const refreshOrder = async () => {
    if (!token || !order) return
    try {
      setOrder(await fetchBillingOrder(token, order.orderNo))
      await load()
    } catch (e) {
      setError((e as Error).message || '刷新订单失败')
    }
  }

  const mockPay = async () => {
    if (!token || !order) return
    setPaying(true)
    setError('')
    try {
      setOrder(await mockPayBillingOrder(token, order.orderNo))
      await load()
    } catch (e) {
      setError((e as Error).message || '模拟支付失败')
    } finally {
      setPaying(false)
    }
  }

  return (
    <div className="flex-1 overflow-y-auto bg-gray-50">
      <div className="mx-auto max-w-4xl px-4 py-8">
        <div className="mb-6">
          <h2 className="text-xl font-semibold text-gray-900">面试次数</h2>
          <p className="mt-1 text-sm text-gray-500">每日免费额度用完后，按次数扣减账户套餐余额。</p>
        </div>

        {error && <div className="mb-4 rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-sm text-red-700">{error}</div>}

        {overview && (
          <>
            <div className="mb-6 grid grid-cols-3 gap-3">
              <div className="rounded-xl border border-gray-200 bg-white p-4">
                <p className="text-xs text-gray-400">可用面试次数</p>
                <p className="mt-2 text-3xl font-bold text-brand-600">{overview.wallet.interviewCredits}</p>
              </div>
              <div className="rounded-xl border border-gray-200 bg-white p-4">
                <p className="text-xs text-gray-400">累计购买</p>
                <p className="mt-2 text-3xl font-bold text-gray-800">{overview.wallet.totalPurchased}</p>
              </div>
              <div className="rounded-xl border border-gray-200 bg-white p-4">
                <p className="text-xs text-gray-400">累计使用</p>
                <p className="mt-2 text-3xl font-bold text-gray-800">{overview.wallet.totalConsumed}</p>
              </div>
            </div>

            <div className="grid gap-4 md:grid-cols-3">
              {overview.plans.map((plan, index) => (
                <div key={plan.code} className={`rounded-2xl border bg-white p-5 ${index === 1 ? 'border-brand-400 shadow-md' : 'border-gray-200'}`}>
                  {index === 1 && <div className="mb-2 text-xs font-semibold text-brand-600">推荐</div>}
                  <h3 className="text-base font-semibold text-gray-900">{plan.name}</h3>
                  <p className="mt-3 text-3xl font-bold text-gray-900">{money(plan.amountFen)}</p>
                  <p className="mt-2 text-sm text-gray-500">包含 {plan.credits} 次面试</p>
                  <button
                    onClick={() => void buy(plan.code)}
                    disabled={loading}
                    className="mt-5 w-full rounded-lg bg-brand-600 py-2.5 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
                  >
                    {loading ? '创建中...' : '立即购买'}
                  </button>
                </div>
              ))}
            </div>
          </>
        )}

        {order && (
          <div className="mt-8 rounded-2xl border border-gray-200 bg-white p-5">
            <div className="flex items-start justify-between gap-4">
              <div>
                <p className="text-xs text-gray-400">订单号</p>
                <p className="mt-1 break-all font-mono text-sm text-gray-800">{order.orderNo}</p>
              </div>
              <span className={`rounded-full px-3 py-1 text-xs font-medium ${order.status === 'PAID' ? 'bg-green-50 text-green-700' : 'bg-yellow-50 text-yellow-700'}`}>
                {statusText(order.status)}
              </span>
            </div>
            <div className="mt-4 grid grid-cols-2 gap-3 text-sm">
              <div><span className="text-gray-400">套餐：</span>{order.planName}</div>
              <div><span className="text-gray-400">金额：</span>{money(order.amountFen)}</div>
              <div><span className="text-gray-400">获得：</span>{order.credits} 次面试</div>
              <div><span className="text-gray-400">渠道：</span>{order.provider}</div>
            </div>
            {order.paymentInstructions && <p className="mt-4 rounded-lg bg-gray-50 p-3 text-sm text-gray-600">{order.paymentInstructions}</p>}
            <div className="mt-4 flex gap-3">
              <button onClick={() => void refreshOrder()} className="rounded-lg border border-gray-200 px-4 py-2 text-sm text-gray-600 hover:bg-gray-50">
                刷新状态
              </button>
              {overview?.mockPaymentEnabled && order.status === 'PENDING' && (
                <button onClick={() => void mockPay()} disabled={paying} className="rounded-lg bg-gray-900 px-4 py-2 text-sm text-white disabled:opacity-50">
                  {paying ? '处理中...' : '模拟支付完成'}
                </button>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  )
}