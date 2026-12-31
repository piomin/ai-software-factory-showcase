import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import TextInput from './TextInput.vue'

describe('TextInput', () => {
  it('emits the typed value for v-model', async () => {
    const wrapper = mount(TextInput, { props: { modelValue: '' } })

    await wrapper.get('input').setValue('Ada Lovelace')
    const updates = wrapper.emitted('update:modelValue')
    expect(updates?.[updates.length - 1]).toEqual(['Ada Lovelace'])
  })

  it('renders the current value', () => {
    const wrapper = mount(TextInput, { props: { modelValue: 'Ada' } })

    expect((wrapper.get('input').element as HTMLInputElement).value).toBe('Ada')
    expect(wrapper.get('input').attributes('type')).toBe('text')
  })

  it('keeps an explicit id or describedby passed as an attribute', () => {
    const wrapper = mount(TextInput, { attrs: { id: 'custom', 'aria-describedby': 'manual' } })

    expect(wrapper.get('input').attributes('id')).toBe('custom')
    expect(wrapper.get('input').attributes('aria-describedby')).toBe('manual')
  })

  it('negative: ignores typing affordances when disabled', () => {
    const wrapper = mount(TextInput, { props: { modelValue: 'kept', disabled: true } })

    const input = wrapper.get('input')
    expect(input.attributes('disabled')).toBeDefined()
    expect((input.element as HTMLInputElement).value).toBe('kept')
  })

  it('negative: a pending input is disabled and announces busy without swallowing the value', () => {
    const wrapper = mount(TextInput, { props: { modelValue: 'Ada', pending: true } })

    const input = wrapper.get('input')
    expect(input.attributes('disabled')).toBeDefined()
    expect(input.attributes('aria-busy')).toBe('true')
    expect((input.element as HTMLInputElement).value).toBe('Ada')
  })
})
