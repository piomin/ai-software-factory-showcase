import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import LoadError from './LoadError.vue'

describe('LoadError', () => {
  it('shows the message and a button that repeats the load', async () => {
    const wrapper = mount(LoadError, { props: { message: 'Events are temporarily unavailable' } })

    expect(wrapper.get('.load-error-message').text()).toBe('Events are temporarily unavailable')
    expect(wrapper.get('.load-error-message').attributes('role')).toBe('alert')
    expect(wrapper.get('.retry-button').text()).toBe('Try again')

    await wrapper.get('.retry-button').trigger('click')

    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('keeps the message but drops the button when repeating cannot change the answer', () => {
    const wrapper = mount(LoadError, {
      props: { message: "We couldn't find that reservation", retryable: false },
    })

    expect(wrapper.get('.load-error-message').text()).toBe("We couldn't find that reservation")
    expect(wrapper.find('.retry-button').exists()).toBe(false)
  })

  it('renders nothing at all when there is no message to show', () => {
    const wrapper = mount(LoadError, { props: { message: null } })

    expect(wrapper.find('.load-error').exists()).toBe(false)
    expect(wrapper.find('.retry-button').exists()).toBe(false)
    expect(wrapper.text()).toBe('')
  })
})
