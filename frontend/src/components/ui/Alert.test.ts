import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import Alert from './Alert.vue'

function mountAlert(props: Record<string, unknown> = {}, text = 'Seat 12A was just sold.') {
  return mount(Alert, { props: props as never, slots: { default: text } })
}

describe('Alert', () => {
  it('shows the message with its variant icon and a polite role by default', () => {
    const wrapper = mountAlert()

    expect(wrapper.text()).toContain('Seat 12A was just sold.')
    expect(wrapper.get('.alert').attributes('role')).toBe('status')
    expect(wrapper.get('.alert').classes()).toContain('alert--info')
    expect(wrapper.findAll('svg')).toHaveLength(1)
  })

  it('interrupts with role=alert for the danger variant', () => {
    const wrapper = mountAlert({ variant: 'danger' })

    expect(wrapper.get('.alert').attributes('role')).toBe('alert')
    expect(wrapper.get('.alert').classes()).toContain('alert--danger')
  })

  it('shows the success variant with its icon', () => {
    const wrapper = mountAlert({ variant: 'success' }, 'Payment confirmed.')

    expect(wrapper.get('.alert').classes()).toContain('alert--success')
    expect(wrapper.text()).toContain('Payment confirmed.')
    expect(wrapper.get('.alert').attributes('role')).toBe('status')
  })

  it('emits dismissed when the dismiss button is used', async () => {
    const wrapper = mountAlert({ dismissible: true })
    await wrapper.get('.alert-dismiss').trigger('click')

    expect(wrapper.emitted('dismissed')).toHaveLength(1)
    expect(wrapper.get('.alert-dismiss').attributes('aria-label')).toBe('Dismiss message')
  })

  it('negative: without dismissible there is no button to click away the message', () => {
    const wrapper = mountAlert()

    expect(wrapper.find('button').exists()).toBe(false)
    expect(wrapper.find('.alert-dismiss').exists()).toBe(false)
  })
})
