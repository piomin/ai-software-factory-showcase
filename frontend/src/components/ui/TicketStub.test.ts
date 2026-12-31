import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import TicketStub from './TicketStub.vue'
import stubSource from './TicketStub.vue?raw'

function mountStub(slots: Record<string, string> = {}, props: Record<string, unknown> = {}) {
  return mount(TicketStub, { props: props as never, slots })
}

describe('TicketStub', () => {
  it('shows the body in the paper panel and the tear-off part in the stub', () => {
    const wrapper = mountStub(
      { default: '<p class="who">Dara Tucker Trio</p>', stub: '<strong>Row 4 · Seat 7</strong>' },
      { orientation: 'horizontal' },
    )

    expect(wrapper.get('[data-testid="ticket-stub-body"]').text()).toBe('Dara Tucker Trio')
    expect(wrapper.get('[data-testid="ticket-stub-coupon"]').text()).toBe('Row 4 · Seat 7')
    expect(wrapper.get('[data-testid="ticket-stub"]').classes()).toContain('ticket-stub--horizontal')
  })

  it('stacks the stub below the body by default', () => {
    const wrapper = mountStub({ default: 'Late set', stub: 'Admit one' })
    const children = Array.from(wrapper.element.children)

    expect(wrapper.get('[data-testid="ticket-stub"]').classes()).toContain('ticket-stub--vertical')
    expect(children.indexOf(wrapper.get('[data-testid="ticket-stub-body"]').element)).toBeLessThan(
      children.indexOf(wrapper.get('[data-testid="ticket-stub-coupon"]').element),
    )
  })

  it('marks the punched tear line as decoration', () => {
    const perforation = mountStub({ default: 'Body', stub: 'Stub' }).get(
      '[data-testid="ticket-stub-perforation"]',
    )

    expect(perforation.attributes('aria-hidden')).toBe('true')
    expect(stubSource).toMatch(/border-(top|left):\s*2px dashed var\(--color-background\)/u)
    expect(stubSource).toContain('background-color: var(--color-paper)')
  })

  it('negative: without a stub slot the panel is plain paper with no tear line', () => {
    const wrapper = mountStub({ default: 'Summary only' })

    expect(wrapper.get('[data-testid="ticket-stub-body"]').text()).toBe('Summary only')
    expect(wrapper.findAll('[data-testid="ticket-stub-perforation"]')).toHaveLength(0)
    expect(wrapper.findAll('[data-testid="ticket-stub-coupon"]')).toHaveLength(0)
  })

  it('negative: with no slot content at all it still renders an empty panel', () => {
    const wrapper = mountStub()

    expect(wrapper.findAll('[data-testid="ticket-stub"]')).toHaveLength(1)
    expect(wrapper.get('[data-testid="ticket-stub-body"]').text()).toBe('')
  })

  it('paints the motif from tokens and leaves amber to actions', () => {
    const styles = stubSource.match(/<style[^>]*>[\s\S]*?<\/style>/u)?.join('\n') ?? ''

    expect(stubSource).toContain('var(--color-paper)')
    expect(stubSource).toContain('var(--color-background)')
    expect(stubSource).toContain('@media print')
    expect(styles).not.toContain('color-accent')
    expect(styles).not.toMatch(/#[0-9a-fA-F]{3,8}\b/u)
  })
})
