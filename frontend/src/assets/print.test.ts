import { describe, expect, it } from 'vitest'

import printCss from './print.css?raw'
import viewSource from '../views/MyTicketsView.vue?raw'

/**
 * The print layout (req 4.3 of #214) is plain CSS, so it is asserted against the stylesheet
 * itself: one ticket per page, the header/nav gone, and the screen wired up to load the rules.
 */
describe('print.css', () => {
  it('applies only to print', () => {
    expect(printCss).toContain('@media print')
  })

  it('starts a new page per ticket card', () => {
    const cardRule = printCss.match(/\.ticket-card\s*\{[^}]*\}/u)?.[0] ?? ''
    expect(cardRule).toMatch(/break-after:\s*page/u)
    expect(cardRule).toMatch(/page-break-after:\s*always/u)
  })

  it('hides the header, the nav and the screen controls', () => {
    const hideRule = printCss.match(/\.app-header[^{]*\{[^}]*\}/u)?.[0] ?? ''
    expect(hideRule).toContain('.app-header')
    expect(hideRule).toContain('.primary-nav')
    expect(hideRule).toContain('.account')
    expect(hideRule).toContain('.print-button')
    expect(hideRule).toMatch(/display:\s*none/u)
  })

  it('prints in black on a white background (req 8.4 of #260)', () => {
    const bodyRule = printCss.match(/body\s*\{[^}]*\}/u)?.[0] ?? ''
    expect(bodyRule).toMatch(/background-color:\s*#ffffff/u)
    expect(bodyRule).toMatch(/color:\s*#000000/u)

    const paperRule = printCss.match(/:root\s*\{[^}]*\}/u)?.[0] ?? ''
    expect(paperRule).toContain('--color-paper: #ffffff')
    expect(paperRule).toContain('--color-background: #000000')
  })

  it('keeps each ticket whole instead of splitting it across pages', () => {
    const cardRule = printCss.match(/\.ticket-card\s*\{[^}]*\}/u)?.[0] ?? ''
    expect(cardRule).toMatch(/break-inside:\s*avoid/u)
  })

  it('is loaded by the My Tickets screen', () => {
    expect(viewSource).toContain("import '../assets/print.css'")
  })
})
