#!/usr/bin/env node
/**
 * Shift-left architecture, mobile-native, and hygiene checks for Grit web.
 * Zero external dependencies; every failure prints actionable remediation instructions.
 */
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

const webRoot = join(fileURLToPath(new URL('.', import.meta.url)), '..')
const srcRoot = join(webRoot, 'src')

/** @type {Array<{ file: string, line: number, rule: string, message: string, fix: string }>} */
const errors = []

function walk(dir) {
  /** @type {string[]} */
  const out = []
  for (const name of readdirSync(dir)) {
    const full = join(dir, name)
    const rel = relative(srcRoot, full).split(sep).join('/')
    if (rel === 'domain/generated' || rel.startsWith('domain/generated/')) continue
    const st = statSync(full)
    if (st.isDirectory()) out.push(...walk(full))
    else out.push(full)
  }
  return out
}

function addError(file, line, rule, message, fix) {
  errors.push({ file: relative(webRoot, file).split(sep).join('/'), line, rule, message, fix })
}

// 1. Check index.html viewport accessibility (mobile-native rule)
const indexHtml = join(webRoot, 'index.html')
const indexLines = readFileSync(indexHtml, 'utf8').split(/\r?\n/)
indexLines.forEach((text, i) => {
  if (/user-scalable\s*=\s*no|maximum-scale\s*=\s*1(?:\.0)?\b/i.test(text)) {
    addError(
      indexHtml,
      i + 1,
      'mobile-native/no-disable-zoom',
      'Viewport disables pinch-zoom.',
      'Remove user-scalable=no / maximum-scale=1; keep input font-size >= 16px instead.',
    )
  }
})

// 2. Scan src/ files
for (const file of walk(srcRoot)) {
  const rel = relative(srcRoot, file).split(sep).join('/')
  const isTest = /\.test\.[jt]sx?$/.test(rel) || rel.startsWith('test/')
  const text = readFileSync(file, 'utf8')
  const lines = text.split(/\r?\n/)

  if (file.endsWith('.css')) {
    let hoverMediaDepth = 0
    let braceDepth = 0
    /** @type {number[]} */
    const hoverMediaEnterDepths = []

    lines.forEach((raw, idx) => {
      const lineNo = idx + 1
      // Strip inline /* ... */ comments on the same line for simple checks
      const line = raw.replace(/\/\*.*?\*\//g, '')

      if (/@media\b[^\{]*hover\s*:\s*hover/.test(line)) {
        hoverMediaEnterDepths.push(braceDepth)
        hoverMediaDepth++
      }

      if (/:hover\b/.test(line) && hoverMediaDepth === 0) {
        addError(
          file,
          lineNo,
          'mobile-native/gated-hover',
          'Ungated :hover rule causes sticky hover states after tap on phones.',
          'Wrap :hover styles inside `@media (hover: hover) and (pointer: fine) { ... }` or use `:active` for touch press feedback.',
        )
      }

      if (/\b100vh\b/.test(line)) {
        addError(
          file,
          lineNo,
          'mobile-native/no-100vh',
          'Raw `100vh` overflows mobile browser chrome.',
          'Replace `100vh` with `100dvh` (for app shells/sheets) or `100svh` (for static heights).',
        )
      }

      if (/transition\s*:\s*all\b/.test(line)) {
        addError(
          file,
          lineNo,
          'motion/no-transition-all',
          '`transition: all` can animate unintended layout properties.',
          'List explicit composited properties instead (e.g. `transition: transform 150ms ease-out, opacity 150ms ease-out`).',
        )
      }

      for (const ch of line) {
        if (ch === '{') braceDepth++
        else if (ch === '}') {
          braceDepth = Math.max(0, braceDepth - 1)
          while (
            hoverMediaEnterDepths.length > 0 &&
            braceDepth <= hoverMediaEnterDepths[hoverMediaEnterDepths.length - 1]
          ) {
            hoverMediaEnterDepths.pop()
            hoverMediaDepth = Math.max(0, hoverMediaDepth - 1)
          }
        }
      }
    })
    continue
  }

  if (!/\.[jt]sx?$/.test(file)) continue

  lines.forEach((raw, idx) => {
    const lineNo = idx + 1
    const trimmed = raw.trim()

    // Dead eslint-disable comments
    if (/eslint-disable/.test(raw)) {
      addError(
        file,
        lineNo,
        'hygiene/no-dead-eslint-disable',
        'Dead `eslint-disable` comment (this repository does not use ESLint).',
        'Remove the `eslint-disable` comment.',
      )
    }

    if (isTest) return
    if (trimmed.startsWith('//') || trimmed.startsWith('*') || trimmed.startsWith('/*')) return

    // Offline privacy invariant: nothing leaves the phone
    const allowLocalSoundFetch = rel === 'ui/motion/modeSwitchFeedback.ts'
    const allowCloudBackupFetch = rel === 'cloud/api.ts'
    if (
      (!allowLocalSoundFetch && !allowCloudBackupFetch && /\bfetch\s*\(/.test(raw)) ||
      /\b(XMLHttpRequest|WebSocket|sendBeacon)\b/.test(raw)
    ) {
      addError(
        file,
        lineNo,
        'privacy/offline-only',
        'Network API usage detected in app code.',
        'Grit is offline apart from its encrypted backup ("Only backups leave the phone", CLAUDE.md). Remove external network calls; only the cloud backup (`cloud/api.ts`) and local sound loading (`ui/motion/modeSwitchFeedback.ts`) are allowed.',
      )
    }

    // History navigation invariant (CLAUDE.md)
    const allowDirectHistory =
      rel === 'ui/components/historyCloses.ts' ||
      rel === 'router.tsx' ||
      rel === 'platform/reloadMarker.ts'
    if (!allowDirectHistory && /\bhistory\.(pushState|go|back)\s*\(/.test(raw)) {
      if (!/afterDialogEntries\s*\(/.test(raw)) {
        addError(
          file,
          lineNo,
          'navigation/use-historyCloses',
          'Direct `history.pushState`/`go`/`back` outside `historyCloses.ts`.',
          'Wrap history steps with `afterDialogEntries(...)` or use `historyBack()` from `web/src/ui/components/historyCloses.ts` so iPhone Back closes open sheets/menus cleanly.',
        )
      }
    }
  })
}

if (errors.length > 0) {
  console.error(`\nGrit web lint found ${errors.length} issue(s):\n`)
  for (const e of errors) {
    console.error(`  ${e.file}:${e.line}  [${e.rule}]`)
    console.error(`    Problem: ${e.message}`)
    console.error(`    Fix:     ${e.fix}\n`)
  }
  process.exit(1)
}

console.log('Grit web lint passed (0 issues).')
