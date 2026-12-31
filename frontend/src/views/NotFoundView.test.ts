import { beforeEach, describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import NotFoundView from './NotFoundView.vue'
import { router } from '../router'

/**
 * The catch-all screen (req 2.5 of #260): an unknown path answers with a designed page that hands
 * the visitor back to the events instead of an empty router outlet.
 */
describe('NotFoundView', () => {
  beforeEach(async () => {
    await router.replace('/')
  })

  it('explains the missing page and links back to the events', () => {
    const wrapper = mount(NotFoundView, { global: { plugins: [router] } })

    expect(wrapper.get('.not-found-code').text()).toBe('404')
    expect(wrapper.get('h2').text()).toBe('Page not found')
    expect(wrapper.text()).toContain('Nothing lives at that address')

    const cta = wrapper.get('a.not-found-cta')
    expect(cta.text()).toBe('Back to events')
    expect(cta.attributes('href')).toBe('/')
  })

  it('offers the reservations as a second way out', () => {
    const wrapper = mount(NotFoundView, { global: { plugins: [router] } })

    const link = wrapper.get('a.not-found-link')
    expect(link.text()).toBe('Your reservations')
    expect(link.attributes('href')).toBe('/my-reservations')
  })
})
