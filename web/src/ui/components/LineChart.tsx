import { useRef, useState, type CSSProperties, type PointerEvent } from 'react'
import { axis, polyline, type ChartSeries } from './chartMath'
import { cx, formatChartValue, formatKg } from './format'
import './charts.css'

export type { ChartSeries } from './chartMath'

export type LineChartProps = {
  /** Up to four series on one shared axis. */
  series: readonly ChartSeries[]
  /** One entry per point; leave entries blank to skip them. */
  xLabels: readonly string[]
  /** Optional label for every point index, shown while scrubbing/tapping the chart. */
  pointLabels?: readonly string[]
  /** Default "kg". */
  unit?: string
  /**
   * Draw the lines in, left to right, when the chart mounts (Progress only). CSS only, with motion on; the DOM is the
   * finished chart from the first frame. Give the chart a `key` that changes when it should draw again.
   */
  fillIn?: boolean
  className?: string
}

function latest(s: ChartSeries): number {
  for (let i = s.values.length - 1; i >= 0; i--) {
    const v = s.values[i]
    if (v != null) return v
  }
  return 0
}

/** Nearest index to `target` that has a non-null reading in at least one series. */
function nearestDataIndex(series: readonly ChartSeries[], count: number, target: number): number | null {
  let best: number | null = null
  let bestDist = Infinity
  for (let i = 0; i < count; i++) {
    if (!series.some((s) => s.values[i] != null)) continue
    const dist = Math.abs(i - target)
    if (dist < bestDist) {
      bestDist = dist
      best = i
    }
  }
  return best
}

/**
 * Change over time on one shared axis. A legend with each series' latest value is always shown;
 * values are written in text colour, the dot beside them carries identity. Touching or dragging
 * across the plot inspects individual points without changing the resting layout.
 */
export function LineChart({ series, xLabels, pointLabels, unit = 'kg', fillIn = false, className }: LineChartProps) {
  const all = series.flatMap((s) => s.values.filter((v): v is number => v != null))
  const summary = series.map((s) => `${s.name} ${formatChartValue(latest(s))} ${unit}`).join(', ')
  const count = Math.max(0, ...series.map((s) => s.values.length))
  const { lo, hi, ticks } = all.length > 0 ? axis(all) : { lo: 0, hi: 1, ticks: [] }
  const x = (i: number) => (count <= 1 ? 0 : (i / (count - 1)) * 100)
  const y = (v: number) => 100 - ((v - lo) / (hi - lo)) * 100

  const [activeIndex, setActiveIndex] = useState<number | null>(null)
  const linesRef = useRef<HTMLDivElement>(null)
  const gesture = useRef<{ id: number; startX: number; moved: boolean; wasActive: number | null } | null>(null)

  const inspected = activeIndex != null && activeIndex < count ? activeIndex : null
  const inspectedDate = inspected != null ? (pointLabels?.[inspected] || xLabels[inspected] || '') : ''

  const indexAtClientX = (clientX: number): number | null => {
    const el = linesRef.current
    if (!el || count === 0) return null
    const rect = el.getBoundingClientRect()
    if (rect.width <= 0) return null
    const ratio = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width))
    const raw = count <= 1 ? 0 : ratio * (count - 1)
    return nearestDataIndex(series, count, raw)
  }

  const onPlotPointerDown = (e: PointerEvent<HTMLDivElement>) => {
    if (all.length === 0 || (e.pointerType === 'mouse' && e.button !== 0)) return
    const idx = indexAtClientX(e.clientX)
    gesture.current = { id: e.pointerId, startX: e.clientX, moved: false, wasActive: inspected }
    if (idx != null) setActiveIndex(idx)
  }

  const onPlotPointerMove = (e: PointerEvent<HTMLDivElement>) => {
    if (all.length === 0) return
    const g = gesture.current
    if (g && g.id === e.pointerId) {
      if (Math.abs(e.clientX - g.startX) > 6) g.moved = true
      const idx = indexAtClientX(e.clientX)
      if (idx != null) setActiveIndex(idx)
      return
    }
    // Hover inspection on fine mouse pointers only (touch never triggers sticky hover).
    if (e.pointerType === 'mouse') {
      const idx = indexAtClientX(e.clientX)
      if (idx != null) setActiveIndex(idx)
    }
  }

  const onPlotPointerUp = (e: PointerEvent<HTMLDivElement>) => {
    const g = gesture.current
    if (!g || g.id !== e.pointerId) return
    gesture.current = null
    const idx = indexAtClientX(e.clientX)
    if (g.moved) {
      setActiveIndex(null)
    } else if (idx != null && g.wasActive === idx) {
      setActiveIndex(null)
    }
  }

  const onPlotPointerCancel = () => {
    gesture.current = null
    setActiveIndex(null)
  }

  const onPlotPointerLeave = (e: PointerEvent<HTMLDivElement>) => {
    if (e.pointerType === 'mouse' && !gesture.current) setActiveIndex(null)
  }

  return (
    <div className={cx('gr-linechart', fillIn && 'gr-fill-in', className)}>
      <div className="gr-legend">
        {series.map((s) => {
          const shown = inspected != null ? s.values[inspected] : latest(s)
          return (
            <span key={s.name} className="gr-legend-item">
              <span className="gr-legend-dot" style={{ background: s.color }} />
              <span className="gr-legend-name body-small">{s.name}</span>
              <span className="gr-legend-value title-small">{shown != null ? formatChartValue(shown) : '—'}</span>
            </span>
          )
        })}
        {inspectedDate !== '' && <span className="gr-legend-date body-small">{inspectedDate}</span>}
      </div>
      <div className="gr-plot body-small" role="img" aria-label={`Line chart. Latest: ${summary}`}>
        {all.length > 0 && (
          <>
            <div className="gr-plot-y" aria-hidden="true">
              <span className="gr-plot-y-sizer">{formatKg(hi)}</span>
              {ticks.map((t) => (
                <span key={t} className="gr-plot-y-label" style={{ top: `${y(t)}%` }}>
                  {formatKg(t)}
                </span>
              ))}
            </div>
            <div className="gr-plot-area" aria-hidden="true">
              {ticks.map((t) => (
                <span key={t} className="gr-plot-grid" style={{ top: `${y(t)}%` }} />
              ))}
              <div
                ref={linesRef}
                className="gr-plot-lines"
                onPointerDown={onPlotPointerDown}
                onPointerMove={onPlotPointerMove}
                onPointerUp={onPlotPointerUp}
                onPointerCancel={onPlotPointerCancel}
                onPointerLeave={onPlotPointerLeave}
              >
                <svg viewBox="0 0 100 100" preserveAspectRatio="none">
                  {series.map((s) => (
                    <polyline
                      key={s.name}
                      points={polyline(s.values.flatMap((v, i) => (v == null ? [] : [{ x: x(i), y: y(v) }])))}
                      stroke={s.color}
                    />
                  ))}
                </svg>
                {inspected != null && <span className="gr-plot-cursor" style={{ left: `${x(inspected)}%` }} />}
                {series.map((s) => {
                  if (inspected != null) {
                    const v = s.values[inspected]
                    if (v == null) return null
                    return <span key={s.name} className="gr-plot-marker gr-plot-marker-active" style={{ left: `${x(inspected)}%`, top: `${y(v)}%`, background: s.color }} />
                  }
                  let last = -1
                  s.values.forEach((v, i) => {
                    if (v != null) last = i
                  })
                  const v = last >= 0 ? s.values[last] : null
                  if (v == null) return null
                  // End marker with a surface ring so it stays readable where lines cross.
                  return <span key={s.name} className="gr-plot-marker" style={{ left: `${x(last)}%`, top: `${y(v)}%`, background: s.color }} />
                })}
              </div>
              <div className="gr-plot-x">
                {xLabels.map((text, i) => {
                  if (text.trim() === '') return null
                  const pos = x(i)
                  const edge = pos <= 0 ? 'gr-plot-x-first' : pos >= 100 ? 'gr-plot-x-last' : undefined
                  const style = edge ? undefined : ({ '--x': pos / 100 } as CSSProperties)
                  return (
                    <span key={i} className={cx('gr-plot-x-label', edge)} style={style}>
                      {text}
                    </span>
                  )
                })}
              </div>
            </div>
          </>
        )}
      </div>
    </div>
  )
}
