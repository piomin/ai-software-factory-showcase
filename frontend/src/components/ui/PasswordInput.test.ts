import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import PasswordInput from './PasswordInput.vue'
import FormField from './FormField.vue'

function mountField(props: Record<string, unknown> = {}) {
  return mount(FormField, {
    props: { label: 'Password', ...props } as never,
    slots: { default: '<PasswordInput :modelValue="\'secret1234\'" name="password" />' },
    global: { components: { PasswordInput } },
  })
}

describe('PasswordInput', () => {
  it('hides the value behind a password type and reveals it on toggle', async () => {
    const wrapper = mount(PasswordInput, { props: { modelValue: 'secret1234' } })

    const input = wrapper.get('input')
    expect(input.attributes('type')).toBe('password')
    expect(wrapper.get('[data-testid="password-toggle"]').attributes('aria-pressed')).toBe('false')

    await wrapper.get('[data-testid="password-toggle"]').trigger('click')

    expect(input.attributes('type')).toBe('text')
    expect(wrapper.get('[data-testid="password-toggle"]').attributes('aria-pressed')).toBe('true')

    await wrapper.get('[data-testid="password-toggle"]').trigger('click')

    expect(input.attributes('type')).toBe('password')
  })

  it('names the toggle accessibly and flips its label with the state', async () => {
    const wrapper = mount(PasswordInput, { props: { modelValue: '' } })
    const toggle = wrapper.get('[data-testid="password-toggle"]')

    expect(toggle.attributes('aria-label')).toBe('Show password')
    await toggle.trigger('click')
    expect(toggle.attributes('aria-label')).toBe('Hide password')
  })

  it('emits the typed value and forwards name and autocomplete for v-model', async () => {
    const wrapper = mount(PasswordInput, {
      props: { modelValue: '', name: 'password', autocomplete: 'new-password' },
    })

    const input = wrapper.get('input')
    expect(input.attributes('name')).toBe('password')
    expect(input.attributes('autocomplete')).toBe('new-password')

    await input.setValue('hunter2')
    const updates = wrapper.emitted('update:modelValue')
    expect(updates?.[updates.length - 1]).toEqual(['hunter2'])
  })

  it('takes the id and error wiring from the surrounding FormField', () => {
    const wrapper = mountField({ error: 'Password must be at least 8 characters' })

    const label = wrapper.get('label')
    const input = wrapper.get('input')
    expect(label.attributes('for')).toBe(input.attributes('id'))
    expect(input.attributes('aria-invalid')).toBe('true')
    expect(input.attributes('aria-describedby')).toBe(wrapper.get('.field-error').attributes('id'))
  })

  it('negative: a disabled or pending field locks the toggle as well as the input', () => {
    const disabled = mount(PasswordInput, { props: { modelValue: 'kept', disabled: true } })
    expect(disabled.get('input').attributes('disabled')).toBeDefined()
    expect(disabled.get('[data-testid="password-toggle"]').attributes('disabled')).toBeDefined()
    expect((disabled.get('input').element as HTMLInputElement).value).toBe('kept')

    const pending = mount(PasswordInput, { props: { modelValue: 'kept', pending: true } })
    expect(pending.get('input').attributes('disabled')).toBeDefined()
    expect(pending.get('[data-testid="password-toggle"]').attributes('disabled')).toBeDefined()
  })
})
