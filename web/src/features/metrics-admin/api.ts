import { requestJson } from '../../shared/lib/http'
import { adminHeaders } from '../product-admin/auth'

// Độ trễ & chi phí của bot (US-42, T-42.2): khớp com.omniai.metrics.AdminMetricsController, api-contracts.md mục
// "Độ trễ & chi phí".
export type MetricsChannel = 'WEB' | 'SHOPEE' | 'TIKTOK'

export interface MetricsSummary {
  replies: number
  conversations: number
  p50Ms: number | null
  p95Ms: number | null
  avgMs: number | null
  maxMs: number | null
  llmReplies: number
  inputTokens: number
  outputTokens: number
  estimatedCostVnd: number
  costVnd: number
  costPerConversationVnd: number | null
  estimatedCostPerConversationVnd: number | null
}

export interface DailyPoint {
  date: string
  channel: MetricsChannel
  replies: number
  p50Ms: number | null
  p95Ms: number | null
  estimatedCostVnd: number
}

export interface MetricsReport {
  from: string
  to: string
  channel: MetricsChannel | null
  freeTier: boolean
  usdVnd: number
  overall: MetricsSummary
  byChannel: { channel: MetricsChannel; summary: MetricsSummary }[]
  daily: DailyPoint[]
  models: { model: string; replies: number; inputTokens: number; outputTokens: number; estimatedCostVnd: number }[]
}

export function fetchMetrics(token: string, from: string, to: string, channel: '' | MetricsChannel): Promise<MetricsReport> {
  const params = new URLSearchParams({ from, to })
  if (channel) params.set('channel', channel)
  return requestJson(`/api/admin/metrics?${params}`, { headers: adminHeaders(token) })
}
