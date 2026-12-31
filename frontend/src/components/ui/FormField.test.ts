import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import FormField from './FormField.vue'
import TextInput from './TextInput.vue'

function mountField(props: Record<string, unknown> = {}, inputProps: Record<string, unknown> = {}) {
  const bindings = Object.entries(inputProps)
    .map(([name, value]) => `:${name}=${JSON.stringify(value)}`)
    .join(' ')
  return mount(FormField, {
    props: { label: 'Customer name', ...props } as never,
    slots: { default: `<TextInput ${bindings} />` },
    global: { components: { TextInput } },
  })
}

describe('FormField', () => {
  it('points the label at the control it wraps', () => {
    const wrapper = mountField()

    const label = wrapper.get('label')
    const input = wrapper.get('input')
    expect(label.text()).toContain('Customer name')
    expect(label.attributes('for')).toBe(input.attributes('id'))
    expect(input.attributes('id')).toBeTruthy()
  })

  it('shows the hint and the error and describes the input with both', () => {
    const wrapper = mountField({ hint: 'As on your ID', error: 'name is required' })

    const input = wrapper.get('input')
    const hintId = wrapper.get('.field-hint').attributes('id')
    const errorId = wrapper.get('.field-error').attributes('id')
    expect(wrapper.get('.field-hint').text()).toBe('As on your ID')
    expect(wrapper.get('.field-error').text()).toBe('name is required')
    expect(wrapper.get('.field-error').attributes('role')).toBe('alert')
    expect(input.attributes('aria-describedby')).toBe(`${hintId} ${errorId}`)
    expect(input.attributes('aria-invalid')).toBe('true')
  })

  it('marks the label when the field is required', () => {
    const wrapper = mountField({ required: true })

    expect(wrapper.find('.field-required').exists()).toBe(true)
    expect(wrapper.get('input').attributes('required')).toBeDefined()
  })

  it('honours an explicit id instead of generating one', () => {
    const wrapper = mountField({ id: 'customer-name' })

    expect(wrapper.get('label').attributes('for')).toBe('customer-name')
    expect(wrapper.get('input').attributes('id')).toBe('customer-name')
  })

  it('negative: omits the hint node when it is blank and leaves the input valid without an error', () => {
    const wrapper = mountField({ hint: '   ' })

    expect(wrapper.find('.field-hint').exists()).toBe(false)
    expect(wrapper.find('.field-error').exists()).toBe(false)
    expect(wrapper.get('input').attributes('aria-describedby')).toBeUndefined()
    expect(wrapper.get('input').attributes('aria-invalid')).toBeUndefined()
    expect(wrapper.get('input').attributes('required')).toBeUndefined()
  })
})
