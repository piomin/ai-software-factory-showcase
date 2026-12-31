import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import Textarea from './Textarea.vue'

describe('Textarea', () => {
  it('emits the typed value for v-model', async () => {
    const wrapper = mount(Textarea, { props: { modelValue: '' } })

    await wrapper.get('textarea').setValue('The venue flooded')
    const updates = wrapper.emitted('update:modelValue')
    expect(updates?.[updates.length - 1]).toEqual(['The venue flooded'])
  })

  it('renders the current value', () => {
    const wrapper = mount(Textarea, { props: { modelValue: 'Reason text' } })

    expect((wrapper.get('textarea').element as HTMLTextAreaElement).value).toBe('Reason text')
  })

  it('negative: pending disables typing and marks the control busy', () => {
    const wrapper = mount(Textarea, { props: { modelValue: 'kept', pending: true } })

    const textarea = wrapper.get('textarea')
    expect(textarea.attributes('disabled')).toBeDefined()
    expect(textarea.attributes('aria-busy')).toBe('true')
    expect((textarea.element as HTMLTextAreaElement).value).toBe('kept')
  })

  it('negative: without a surrounding field it renders no aria wiring of its own', () => {
    const wrapper = mount(Textarea, { props: { modelValue: '' } })

    const textarea = wrapper.get('textarea')
    expect(textarea.attributes('aria-invalid')).toBeUndefined()
    expect(textarea.attributes('aria-describedby')).toBeUndefined()
    expect(textarea.attributes('id')).toBeUndefined()
  })
})
