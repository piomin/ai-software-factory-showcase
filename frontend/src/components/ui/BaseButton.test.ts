import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import BaseButton from './BaseButton.vue'

function mountButton(props: Record<string, unknown> = {}, text = 'Book now') {
  return mount(BaseButton, { props: props as never, slots: { default: text } })
}

describe('BaseButton', () => {
  it('renders an enabled button with the slot text and a real type', () => {
    const wrapper = mountButton({ type: 'submit' })

    const button = wrapper.get('button')
    expect(button.text()).toBe('Book now')
    expect(button.attributes('type')).toBe('submit')
    expect(button.attributes('disabled')).toBeUndefined()
    expect(button.classes()).toContain('base-button--primary')
  })

  it('maps every variant to its own style class', () => {
    for (const variant of ['primary', 'secondary', 'danger', 'quiet'] as const) {
      const wrapper = mountButton({ variant })
      expect(wrapper.get('button').classes()).toContain(`base-button--${variant}`)
    }
  })

  it('emits the click event while idle', async () => {
    const wrapper = mountButton()
    await wrapper.get('button').trigger('click')

    expect(wrapper.emitted('click')).toHaveLength(1)
  })

  it('negative: a pending button blocks the click, marks itself busy and shows a spinner', async () => {
    const wrapper = mountButton({ pending: true })

    const button = wrapper.get('button')
    expect(button.attributes('disabled')).toBeDefined()
    expect(button.attributes('aria-busy')).toBe('true')
    expect(button.classes()).toContain('is-pending')
    expect(wrapper.find('svg.base-icon--spin').exists()).toBe(true)

    await button.trigger('click')
    expect(wrapper.emitted('click')).toBeUndefined()
  })

  it('negative: a disabled button emits nothing either', async () => {
    const wrapper = mountButton({ disabled: true, variant: 'danger' })

    expect(wrapper.get('button').attributes('disabled')).toBeDefined()
    expect(wrapper.find('svg').exists()).toBe(false)

    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('click')).toBeUndefined()
  })
})
