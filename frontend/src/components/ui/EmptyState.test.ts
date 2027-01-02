import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import EmptyState from './EmptyState.vue'

function mountEmpty(props: Record<string, unknown> = {}, slots: Record<string, string> = {}) {
  return mount(EmptyState, { props: { title: 'No tickets yet', ...props } as never, slots })
}

describe('EmptyState', () => {
  it('shows the title, description and the action from the default slot', () => {
    const wrapper = mountEmpty(
      { description: 'Buy something and your tickets will show up here.' },
      { default: '<button type="button">Browse events</button>' },
    )

    expect(wrapper.get('.empty-state-title').text()).toBe('No tickets yet')
    expect(wrapper.get('.empty-state-description').text()).toBe(
      'Buy something and your tickets will show up here.',
    )
    expect(wrapper.get('.empty-state-action button').text()).toBe('Browse events')
  })

  it('falls back to the kit inbox icon', () => {
    const wrapper = mountEmpty()

    expect(wrapper.findAll('.empty-state-icon svg')).toHaveLength(1)
  })

  it('lets the screen swap the icon via the icon slot', () => {
    const wrapper = mountEmpty({}, { icon: '<svg data-testid="custom" />' })

    expect(wrapper.find('[data-testid="custom"]').exists()).toBe(true)
    expect(wrapper.findAll('.empty-state-icon svg')).toHaveLength(1)
  })

  it('negative: without a description or action nothing extra is rendered', () => {
    const wrapper = mountEmpty({ description: '   ' })

    expect(wrapper.find('.empty-state-description').exists()).toBe(false)
    expect(wrapper.find('.empty-state-action').exists()).toBe(false)
    expect(wrapper.findAll('svg')).toHaveLength(1)
  })
})
