export interface UsageSummary {
  callCount: number
  promptTokens: number
  completionTokens: number
  totalTokens: number
  estimatedCost: number
  averageDurationMs: number
}

export async function fetchUsageSummary(token: string, days = 30): Promise<UsageSummary> {
  const res = await fetch(`/api/usage/summary?days=${days}`, {
    headers: { Authorization: `Bearer ${token}` },
  })
  if (!res.ok) {
    const body = await res.json().catch(() => ({})) as { error?: string }
    const err = new Error(body.error || `请求失败 (${res.status})`) as Error & { status?: number }
    err.status = res.status
    throw err
  }
  return res.json()
}