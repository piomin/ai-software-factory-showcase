import { beforeEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import App from './App.vue'
import appSource from './App.vue?raw'
import indexHtml from '../index.html?raw'
import faviconSvg from '../public/favicon.svg?raw'
import { router } from './router'
import { resetAuth } from './composables/useAuth'
import {
  declarationsBeyondInteractionCap,
  declarationsWithDelay,
  hasInstantChangeFallback,
  reducedMotionBlocks,
  stylesOf,
} from './styles/reducedMotion'

const ViewStub = { template: '<div class="view-stub" />' }

function mountShell() {
  return mount(App, {
    global: {
      plugins: [router],
      stubs: { RouterView: ViewStub },
    },
  })
}

/** Vue ends a transition a frame or two after it starts; jsdom needs the frames to be waited for. */
async function settled(): Promise<void> {
  await flushPromises()
  await new Promise((resolve) => requestAnimationFrame(() => resolve(null)))
  await new Promise((resolve) => requestAnimationFrame(() => resolve(null)))
  await flushPromises()
}

/**
 * The shell (req 2 of #260): header, one content column and a footer, with the column width coming
 * from the route's `meta.layout` and never from a cap baked into `App.vue`.
 */
describe('app shell', () => {
  beforeEach(async () => {
    sessionStorage.clear()
    resetAuth()
    await router.replace('/')
  })

  it('renders header, main and footer landmarks', () => {
    const wrapper = mountShell()

    expect(wrapper.find('header.app-header').exists()).toBe(true)
    expect(wrapper.get('main').attributes('id')).toBe('main-content')
    expect(wrapper.find('footer.app-footer').exists()).toBe(true)
    expect(wrapper.get('a.skip-link').text()).toBe('Skip to content')
  })

  it('gives the events list the wide content column', () => {
    const wrapper = mountShell()

    expect(wrapper.get('main').classes()).toContain('app-content--wide')
  })

  it('switches to the narrow column when the route asks for it', async () => {
    const wrapper = mountShell()

    await router.replace('/events/7')

    expect(wrapper.get('main').classes()).toContain('app-content--narrow')
    expect(wrapper.get('main').classes()).not.toContain('app-content--wide')
  })

  it('does not re-introduce a global 800px cap or a second #app element', () => {
    const template = appSource.match(/<template>[\s\S]*?<\/template>/u)?.[0] ?? ''
    expect(appSource).not.toMatch(/max-width:\s*800px/u)
    expect(template).not.toMatch(/id=["']app["']/u)

    const wrapper = mountShell()
    expect(wrapper.find('#app').exists()).toBe(false)
  })

  it('points the favicon at the bundled wordmark asset', () => {
    expect(indexHtml).toContain('href="/favicon.svg"')
    expect(indexHtml).not.toContain('vite.svg')
    expect(faviconSvg).toContain('<svg')
  })

  it('shows the designed 404 screen inside the shell for an unknown path', async () => {
    const wrapper = mount(App, { global: { plugins: [router] } })

    await router.push('/this-path-does-not-exist')
    await flushPromises()

    expect(wrapper.text()).toContain('Page not found')
    expect(wrapper.get('a.not-found-cta').attributes('href')).toBe('/')
    expect(document.title).toBe('Page not found · Ticket Booking')
  })

  it('transitions the incoming screen in one interaction-capped beat (#313, 12.1)', () => {
    const styles = stylesOf(appSource)

    expect(appSource).toMatch(/<Transition name="route-change">\s*<RouterView\s*\/>\s*<\/Transition>/u)
    expect(declarationsBeyondInteractionCap(styles, 'transition')).toEqual([])
    expect(declarationsWithDelay(styles)).toEqual([])
    // Only the entering screen animates; the outgoing one leaves the flow, so screens never stack.
    expect(styles).toMatch(/\.route-change-leave-active\s*\{[^}]*display:\s*none/u)
    // Reduced motion takes the transition off and removes the frame it would have left behind (12.3).
    expect(hasInstantChangeFallback(styles)).toBe(true)
    expect(reducedMotionBlocks(styles)[0]).toMatch(/\.route-change-enter-from\s*\{[^}]*opacity:\s*1/u)
  })

  it('leaves only the new screen on stage when the route changes', async () => {
    const wrapper = mount(App, { global: { plugins: [router] } })

    await router.push('/this-path-does-not-exist')
    await settled()
    expect(wrapper.text()).toContain('Page not found')

    await router.push('/')
    await settled()

    expect(wrapper.text()).not.toContain('Page not found')
    expect(wrapper.findAll('main > *')).toHaveLength(1)
  })
})
