import { useState, type MouseEvent } from 'react'
import type { DailyPoint, MetricsChannel } from './api'
import { CHANNEL_LABEL, CHANNEL_ORDER, formatMs } from './format'

// Biểu đồ SVG tự vẽ (web không có thư viện biểu đồ). Theo skill dataviz: màu theo kênh cố định (không theo thứ hạng),
// 1 trục y, nét 2px, điểm ≥ 8px, lưới nhạt, chú thích luôn có + nhãn trực tiếp cuối đường, hover có tooltip.


const W = 720
const H = 260
const PAD = { top: 16, right: 96, bottom: 32, left: 56 }

/** Mốc trục "đẹp": 0 và 4 vạch chia đều, làm tròn lên 1/2/5 × 10^n. */
function niceMax(v: number): number {
  if (v <= 0) return 1
  const step = Math.pow(10, Math.floor(Math.log10(v / 4)))
  for (const m of [1, 2, 2.5, 5, 10]) if (step * m * 4 >= v) return step * m * 4
  return v
}

const shortDate = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}`

interface LineProps {
  daily: DailyPoint[]
  dates: string[]
  /** Ngưỡng NFR-01 (p95 < 5 s), vẽ vạch đứt. */
  target: number
}

/** p95 theo ngày, mỗi kênh 1 đường. */
export function P95LineChart({ daily, dates, target }: LineProps) {
  const [hover, setHover] = useState<number | null>(null)
  const channels = CHANNEL_ORDER.filter((c) => daily.some((d) => d.channel === c))
  const value = (c: MetricsChannel, date: string) => daily.find((d) => d.channel === c && d.date === date)?.p95Ms ?? null
  const max = niceMax(Math.max(target, ...daily.map((d) => d.p95Ms ?? 0)))
  const iw = W - PAD.left - PAD.right
  const ih = H - PAD.top - PAD.bottom
  const x = (i: number) => PAD.left + (dates.length <= 1 ? iw / 2 : (i * iw) / (dates.length - 1))
  const y = (v: number) => PAD.top + ih - (v / max) * ih
  const ticks = [0, 1, 2, 3, 4].map((k) => (max * k) / 4)
  const labelEvery = Math.max(1, Math.ceil(dates.length / 8))

  // Nhãn trực tiếp cuối đường: dàn ra cách nhau ≥ 16px để không đè nhau khi các đường gần nhau.
  const ends = channels.map((c) => {
    const idx = dates.map((d, i) => (value(c, d) !== null ? i : -1)).filter((i) => i >= 0)
    const i = idx[idx.length - 1]
    return i === undefined ? null : { c, i, y: y(value(c, dates[i])!) }
  }).filter((e) => e !== null).sort((a, b) => a.y - b.y)
  for (let k = 1; k < ends.length; k++) ends[k].y = Math.max(ends[k].y, ends[k - 1].y + 16)

  function onMove(e: MouseEvent<SVGRectElement>) {
    const box = e.currentTarget.getBoundingClientRect()
    const px = ((e.clientX - box.left) / box.width) * iw
    const i = dates.length <= 1 ? 0 : Math.round((px / iw) * (dates.length - 1))
    setHover(Math.max(0, Math.min(dates.length - 1, i)))
  }

  return (
    <figure className="viz">
      <figcaption className="viz-title">p95 độ trễ theo ngày</figcaption>
      <Legend channels={channels} extra="Mục tiêu p95 < 5 s" />
      <div className="viz-plot">
        <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Biểu đồ đường p95 độ trễ theo ngày, mỗi kênh một đường. Số liệu chi tiết ở bảng bên dưới.">
          {ticks.map((t) => (
            <g key={t}>
              <line className="viz-grid" x1={PAD.left} x2={W - PAD.right} y1={y(t)} y2={y(t)} />
              <text className="viz-axis" x={PAD.left - 8} y={y(t)} textAnchor="end" dominantBaseline="middle">{formatMs(t)}</text>
            </g>
          ))}
          {dates.map((d, i) => (i % labelEvery === 0 || i === dates.length - 1) && (
            <text key={d} className="viz-axis" x={x(i)} y={H - 10} textAnchor="middle">{shortDate(d)}</text>
          ))}
          <line className="viz-target" x1={PAD.left} x2={W - PAD.right} y1={y(target)} y2={y(target)} />
          {channels.map((c) => {
            const pts = dates.map((d, i) => ({ i, v: value(c, d) })).filter((p): p is { i: number; v: number } => p.v !== null)
            const path = pts.map((p, k) => `${k === 0 ? 'M' : 'L'}${x(p.i)},${y(p.v)}`).join(' ')
            return (
              <g key={c} className={`viz-series viz-${c.toLowerCase()}`}>
                {pts.length > 1 && <path d={path} className="viz-line" />}
                {pts.map((p) => <circle key={p.i} cx={x(p.i)} cy={y(p.v)} r={hover === p.i ? 5 : pts.length === 1 ? 4 : 0} className="viz-dot" />)}
              </g>
            )
          })}
          {ends.map((e) => (
            <text key={e.c} className="viz-direct" x={x(e.i) + 8} y={e.y} dominantBaseline="middle">{CHANNEL_LABEL[e.c]}</text>
          ))}
          {hover !== null && <line className="viz-crosshair" x1={x(hover)} x2={x(hover)} y1={PAD.top} y2={PAD.top + ih} />}
          <rect x={PAD.left} y={PAD.top} width={iw} height={ih} fill="transparent" onMouseMove={onMove} onMouseLeave={() => setHover(null)} />
        </svg>
        {hover !== null && (
          <div className="viz-tooltip" style={{ left: `${(x(hover) / W) * 100}%` }} role="status">
            <strong>{shortDate(dates[hover])}</strong>
            {channels.map((c) => (
              <span key={c}><i className={`viz-key viz-${c.toLowerCase()}`} />{CHANNEL_LABEL[c]}: {formatMs(value(c, dates[hover]))}</span>
            ))}
          </div>
        )}
      </div>
    </figure>
  )
}

interface BarProps {
  title: string
  rows: { channel: MetricsChannel; value: number | null }[]
  format: (v: number | null) => string
  note?: string
}

/** Thanh ngang, 1 thanh / kênh, nhãn giá trị ở đầu thanh. */
export function ChannelBarChart({ title, rows, format, note }: BarProps) {
  const [hover, setHover] = useState<MetricsChannel | null>(null)
  const max = niceMax(Math.max(0, ...rows.map((r) => r.value ?? 0)))
  const bw = 520
  return (
    <figure className="viz">
      <figcaption className="viz-title">{title}</figcaption>
      {note && <p className="viz-note">{note}</p>}
      <div className="viz-bars">
        {rows.map((r) => {
          const pct = r.value === null ? 0 : Math.max(0.5, (r.value / max) * 100)
          return (
            <div key={r.channel} className={`viz-bar-row viz-${r.channel.toLowerCase()}`} onMouseEnter={() => setHover(r.channel)}
              onMouseLeave={() => setHover(null)} title={`${CHANNEL_LABEL[r.channel]}: ${format(r.value)}`}>
              <span className="viz-bar-label">{CHANNEL_LABEL[r.channel]}</span>
              <svg viewBox={`0 0 ${bw} 20`} preserveAspectRatio="none" className="viz-bar-track" aria-hidden="true">
                <rect x={0} y={2} width={(pct / 100) * bw} height={16} rx={4} className={hover === r.channel ? 'viz-bar is-hover' : 'viz-bar'} />
              </svg>
              <span className="viz-bar-value">{format(r.value)}</span>
            </div>
          )
        })}
      </div>
    </figure>
  )
}

function Legend({ channels, extra }: { channels: MetricsChannel[]; extra?: string }) {
  return (
    <ul className="viz-legend">
      {channels.map((c) => <li key={c}><i className={`viz-key viz-${c.toLowerCase()}`} />{CHANNEL_LABEL[c]}</li>)}
      {extra && <li><i className="viz-key viz-key-target" />{extra}</li>}
    </ul>
  )
}
