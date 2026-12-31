import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

import TicketQr from './TicketQr.vue'

const { ticketQrSvg } = vi.hoisted(() => ({ ticketQrSvg: vi.fn<(code: string, size?: number) => string>() }))

vi.mock('../utils/ticketQr', () => ({ ticketQrSvg }))

function svgOf(code: string, options: { size?: number } = {}): ReturnType<typeof mount> {
  ticketQrSvg.mockImplementation(
    (value: string) => `<svg class="ticket-qr-svg" data-qr-source="${value}"></svg>`,
  )
  return mount(TicketQr, { props: { code, ...(options.size !== undefined ? { size: options.size } : {}) } })
}

describe('TicketQr', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders the QR of the code as inline SVG, never a canvas', () => {
    const wrapper = svgOf('TKT-9f2c-4a71')

    const qr = wrapper.get('[data-testid="ticket-qr"]')
    expect(qr.find('svg').exists()).toBe(true)
    expect(qr.html()).toContain('data-qr-source="TKT-9f2c-4a71"')
    expect(wrapper.find('canvas').exists()).toBe(false)
  })

  it('falls back to the compact 160 px edge when no size is asked for', () => {
    svgOf('TKT-9f2c-4a71')

    expect(ticketQrSvg).toHaveBeenCalledWith('TKT-9f2c-4a71', 160)
  })

  it('forwards an explicit scannable size to the renderer (req 8.2 of #260)', () => {
    svgOf('TKT-9f2c-4a71', { size: 240 })

    expect(ticketQrSvg).toHaveBeenCalledWith('TKT-9f2c-4a71', 240)
  })
})
