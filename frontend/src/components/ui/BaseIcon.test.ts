import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import BaseIcon from './BaseIcon.vue'
import { ICON_PATHS } from './icons'

function mountIcon(props: Record<string, unknown>) {
  return mount(BaseIcon, { props: props as never })
}

describe('BaseIcon', () => {
  it('renders the path data of the requested icon', () => {
    const wrapper = mountIcon({ name: 'check' })

    const paths = wrapper.findAll('path').map((path) => path.attributes('d'))
    expect(paths).toEqual([...ICON_PATHS.check])
  })

  it('exposes a title to assistive tech when one is given', () => {
    const wrapper = mountIcon({ name: 'ticket', title: 'Your tickets' })

    expect(wrapper.get('svg').attributes('role')).toBe('img')
    expect(wrapper.get('title').text()).toBe('Your tickets')
    const labelledBy = wrapper.get('svg').attributes('aria-labelledby')
    expect(wrapper.get('title').attributes('id')).toBe(labelledBy)
    expect(wrapper.get('svg').attributes('aria-hidden')).toBeUndefined()
  })

  it('keeps the spinner spinning on its own', () => {
    const wrapper = mountIcon({ name: 'spinner' })

    expect(wrapper.get('svg').classes()).toContain('base-icon--spin')
    expect(mountIcon({ name: 'check' }).get('svg').classes()).not.toContain('base-icon--spin')
  })

  it('negative: stays decorative by default and renders no paths for an unknown icon name', () => {
    const decorative = mountIcon({ name: 'info' })
    expect(decorative.get('svg').attributes('aria-hidden')).toBe('true')
    expect(decorative.find('title').exists()).toBe(false)
    expect(decorative.find('svg').attributes('role')).toBeUndefined()

    const unknown = mountIcon({ name: 'not-an-icon' })
    expect(unknown.find('svg').exists()).toBe(true)
    expect(unknown.findAll('path')).toHaveLength(0)
  })
})
