import type { MetricsChannel } from './api'

export const CHANNEL_LABEL: Record<MetricsChannel, string> = { WEB: 'Web', SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }
export const CHANNEL_ORDER: MetricsChannel[] = ['WEB', 'SHOPEE', 'TIKTOK']

export const formatMs = (ms: number | null) =>
  ms === null ? '—' : ms >= 1000 ? `${(ms / 1000).toLocaleString('vi-VN', { maximumFractionDigits: 2 })} s` : `${Math.round(ms)} ms`
