import { describe, expect, it } from 'vitest'

/**
 * Token discipline for the UI kit (issue #271, req 1.1/1.2 of #260): colours, spacing, radii,
 * shadows and motion may only enter component styles through the custom properties defined in
 * `styles/tokens.css`. Asserted against the raw single-file-component text because scoped styles
 * cannot be resolved reliably in jsdom; the check runs on the shipped files, not on a fixture.
 */
const sources = import.meta.glob('./*.vue', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>

const componentPaths = Object.keys(sources)

const HEX_COLOR = /#[0-9a-fA-F]{3,8}\b/u
const RAW_COLOR_FUNCTION = /\b(?:rgb|hsl)a?\s*\(/u
const LITERAL_MOTION_TIME = /(?:transition|animation)[^;}]*\b\d+(?:\.\d+)?m?s/u
const LITERAL_LAYOUT_UNIT =
  /(?:margin|padding|border-radius|box-shadow|gap|font-family)\s*:[^;]*\b\d+(?:px|rem|em)\b/u

function stylesOf(path: string): string {
  return sources[path].match(/<style[^>]*>[\s\S]*?<\/style>/gu)?.join('\n') ?? ''
}

describe('UI kit token discipline', () => {
  it('has component sources to audit', () => {
    expect(componentPaths.length).toBeGreaterThanOrEqual(11)
  })

  it('declares no raw hex or rgb/hsl colors in any component', () => {
    const offenders = componentPaths.filter(
      (path) => HEX_COLOR.test(stylesOf(path)) || RAW_COLOR_FUNCTION.test(stylesOf(path)),
    )
    expect(offenders).toEqual([])
  })

  it('derives every margin, padding, radius, shadow, gap and font value from a token', () => {
    const offenders = componentPaths.filter((path) => LITERAL_LAYOUT_UNIT.test(stylesOf(path)))
    expect(offenders).toEqual([])
  })

  it('writes no literal durations into transition or animation (12.1: only token motion)', () => {
    const offenders = componentPaths.filter((path) => LITERAL_MOTION_TIME.test(stylesOf(path)))
    expect(offenders).toEqual([])
  })

  it('gives every transition it declares a token duration', () => {
    const offenders: string[] = []
    for (const path of componentPaths) {
      const styles = stylesOf(path)
      for (const declaration of styles.match(/transition:[^;]+;/gu) ?? []) {
        if (!declaration.includes('var(--motion-')) {
          offenders.push(`${path}: ${declaration}`)
        }
      }
    }
    expect(offenders).toEqual([])
  })
})
