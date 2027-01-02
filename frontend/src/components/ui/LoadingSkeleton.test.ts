import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import LoadingSkeleton from './LoadingSkeleton.vue'

describe('LoadingSkeleton', () => {
  it('announces itself as a busy loading region', () => {
    const wrapper = mount(LoadingSkeleton)

    const root = wrapper.get('[role="status"]')
    expect(root.attributes('aria-busy')).toBe('true')
    expect(wrapper.get('.loading-skeleton-label').text()).toBe('Loading')
  })

  it('renders the requested number of bars, each hidden from assistive tech', () => {
    const wrapper = mount(LoadingSkeleton, { props: { lines: 4 } })

    const bars = wrapper.findAll('.loading-skeleton-line')
    expect(bars).toHaveLength(4)
    for (const bar of bars) {
      expect(bar.attributes('aria-hidden')).toBe('true')
    }
  })

  it('uses a custom label', () => {
    const wrapper = mount(LoadingSkeleton, { props: { label: 'Loading events' } })

    expect(wrapper.get('.loading-skeleton-label').text()).toBe('Loading events')
  })

  it('negative: zero or negative line counts still leave one visible placeholder', () => {
    expect(mount(LoadingSkeleton, { props: { lines: 0 } }).findAll('.loading-skeleton-line')).toHaveLength(1)
    expect(mount(LoadingSkeleton, { props: { lines: -3 } }).findAll('.loading-skeleton-line')).toHaveLength(1)
  })
})
