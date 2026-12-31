import { describe, expect, it } from 'vitest'

import { ticketQrSvg } from './ticketQr'

describe('ticketQrSvg', () => {
  it('renders the code as an inline SVG without any canvas', () => {
    const svg = ticketQrSvg('TKT-9f2c-4a71')

    expect(svg).toContain('<svg')
    expect(svg).toContain('</svg>')
    expect(svg).toContain('<rect')
    expect(svg).toContain('<path')
    expect(svg).not.toContain('canvas')
  })

  it('is deterministic: the same code always yields the same QR', () => {
    expect(ticketQrSvg('TKT-9f2c-4a71')).toBe(ticketQrSvg('TKT-9f2c-4a71'))
  })

  it('encodes the code itself, so different codes produce different QRs', () => {
    expect(ticketQrSvg('TKT-9f2c-4a71')).not.toBe(ticketQrSvg('TKT-9f2c-4a72'))
  })

  it('honours the requested square size', () => {
    const svg = ticketQrSvg('TKT-9f2c-4a71', 240)

    expect(svg).toContain('width="240"')
    expect(svg).toContain('height="240"')
  })

  it('refuses an empty code instead of rendering a scannable nothing', () => {
    expect(() => ticketQrSvg('')).toThrow()
  })
})
