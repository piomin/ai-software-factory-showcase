import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import StatusBadge from './StatusBadge.vue'

function mountBadge(props: Record<string, unknown> = {}) {
  return mount(StatusBadge, { props: props as never })
}

describe('StatusBadge', () => {
  it.each([
    ['CONFIRMED', 'Confirmed', 'success'],
    ['PENDING_PAYMENT', 'Awaiting payment', 'accent'],
    ['EXPIRED', 'Expired', 'danger'],
    ['DRAFT', 'Draft', 'neutral'],
  ] as const)('renders %s as "%s" in the %s tone', (status, text, tone) => {
    const wrapper = mountBadge({ status })

    expect(wrapper.text()).toBe(text)
    expect(wrapper.get('.status-badge').attributes('data-tone')).toBe(tone)
    expect(wrapper.get('.status-badge').classes()).toContain(`status-badge--${tone}`)
  })

  it('allows overriding tone and keeps an explicit label verbatim', () => {
    const wrapper = mountBadge({ status: 'CONFIRMED', tone: 'neutral', label: 'Paid' })

    expect(wrapper.text()).toBe('Paid')
    expect(wrapper.get('.status-badge').attributes('data-tone')).toBe('neutral')
  })

  it('renders a missing status as the shared placeholder', () => {
    expect(mountBadge({}).text()).toBe('-')
    expect(mountBadge({ status: null }).text()).toBe('-')
  })

  it('negative: an unknown status becomes readable words in a neutral badge, never the raw enum', () => {
    const wrapper = mountBadge({ status: 'SOME_NEW_STATE' })

    expect(wrapper.text()).toBe('Some new state')
    expect(wrapper.text()).not.toContain('SOME_NEW_STATE')
    expect(wrapper.get('.status-badge').attributes('data-tone')).toBe('neutral')
  })
})
