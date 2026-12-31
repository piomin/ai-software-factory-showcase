import { describe, expect, it } from 'vitest'

import tokensCss from './tokens.css?raw'
import mainTs from '../main.ts?raw'

const TOKEN_COLORS: Record<string, string> = {
  'color-background': '#0B1416',
  'color-surface': '#132124',
  'color-surface-raised': '#1B2D31',
  'color-border-control': '#6B888C',
  'color-text': '#F3EFE4',
  'color-text-muted': '#A3B3B3',
  'color-paper': '#F3EFE4',
  'color-accent': '#FFB238',
  'color-success': '#5FD39A',
  'color-danger': '#FF8A80',
}

const INTERACTION_MOTIONS = ['motion-fast', 'motion-base', 'motion-interaction']

const sources = import.meta.glob('../**/*.{ts,vue,css}', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>

/**
 * Design tokens (req 1.1 of #260): the single place where colors, spacing, radii, shadows and
 * motion are defined, plus the self-hosted font wiring (N6/N7). Asserted against the stylesheet
 * text because Vitest/jsdom does not resolve custom properties across imported CSS.
 */
describe('design tokens', () => {
  it.each(Object.entries(TOKEN_COLORS))('defines --%s as %s', (token, value) => {
    expect(tokensCss).toContain(`--${token}: ${value};`)
  })

  it('defines the spacing, radius, shadow and easing scales', () => {
    for (const token of ['--space-', '--radius-', '--shadow-', '--easing-']) {
      expect(tokensCss).toContain(token)
    }
  })

  it.each(INTERACTION_MOTIONS)('keeps interaction duration --%s at or below 300ms', (token) => {
    const declared = tokensCss.match(new RegExp(`--${token}:\\s*([\\d.]+)(s|ms);`, 'u'))
    expect(declared).not.toBeNull()
    const ms = Number(declared![1]) * (declared![2] === 's' ? 1000 : 1)
    expect(ms).toBeLessThanOrEqual(300)
  })

  it('gives the payment success its own 1.5s duration (12.1)', () => {
    expect(tokensCss).toContain('--motion-payment-success: 1.5s;')
  })

  it('sets a dark base on body using the tokens', () => {
    const bodyRule = tokensCss.match(/body\s*\{[^}]*\}/u)?.[0] ?? ''
    expect(bodyRule).toContain('var(--color-background)')
    expect(bodyRule).toContain('var(--color-text)')
    expect(bodyRule).toContain('var(--font-body)')
  })

  it('offers tabular figures for prices, counters and countdowns', () => {
    expect(tokensCss).toMatch(/\.tabular-figures\s*\{[^}]*font-variant-numeric:\s*tabular-nums/u)
  })
})

describe('font and token wiring (main.ts)', () => {
  it('imports both bundled fontsource variable fonts', () => {
    expect(mainTs).toContain('@fontsource-variable/bricolage-grotesque')
    expect(mainTs).toContain('@fontsource-variable/instrument-sans')
  })

  it('imports the design tokens', () => {
    expect(mainTs).toContain('./styles/tokens.css')
  })

  it('loads no fonts from an external CDN (N6/N7)', () => {
    const offenders = Object.entries(sources)
      .filter(([path]) => !path.endsWith('.test.ts'))
      .filter(([, content]) => /fonts\.(googleapis|gstatic)\.com|@import\s+url\(["']?https?:\/\//u.test(content))
      .map(([path]) => path)
    expect(offenders).toEqual([])
  })
})
