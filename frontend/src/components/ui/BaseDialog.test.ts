import { afterEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'

import BaseDialog from './BaseDialog.vue'

let host: HTMLDivElement | null = null

function attach(): HTMLDivElement {
  host = document.createElement('div')
  document.body.appendChild(host)
  return host
}

function mountDialog(props: Record<string, unknown> = {}, slots: Record<string, string> = {}) {
  return mount(BaseDialog, {
    props: { open: true, title: 'Cancel tonight?', ...props } as never,
    slots: { default: '<p id="body-copy">Body text</p><button id="inner-last" type="button">Confirm</button>', ...slots },
    attachTo: attach(),
    global: { stubs: { teleport: true } },
  })
}

afterEach(() => {
  host?.remove()
  host = null
})

const Host = defineComponent({
  components: { BaseDialog },
  data(): { open: boolean } {
    return { open: false }
  },
  render() {
    return h('div', [
      h('button', { id: 'opener', type: 'button', onClick: () => (this.open = true) }, 'Open'),
      h(
        BaseDialog,
        { title: 'Hosted', open: this.open, onClose: () => (this.open = false) },
        { default: () => [h('button', { id: 'inner-first', type: 'button' }, 'Keep'), h('button', { id: 'inner-last', type: 'button' }, 'Really cancel')] },
      ),
    ])
  },
})

async function openHost() {
  const hostWrapper = mount(Host, {
    attachTo: attach(),
    global: { stubs: { teleport: true } },
  })
  const opener = hostWrapper.get('#opener').element as HTMLElement
  opener.focus()
  await hostWrapper.get('#opener').trigger('click')
  await flushPromises()
  return { hostWrapper, opener }
}

describe('BaseDialog', () => {
  it('renders a labelled modal when open', () => {
    const wrapper = mountDialog({}, { footer: '<button type="button">Save</button>' })

    const dialog = wrapper.get('[role="dialog"]')
    expect(dialog.attributes('aria-modal')).toBe('true')
    expect(dialog.attributes('aria-labelledby')).toBe(wrapper.get('.dialog-title').attributes('id'))
    expect(wrapper.get('.dialog-title').text()).toBe('Cancel tonight?')
    expect(wrapper.get('#body-copy').text()).toBe('Body text')
    expect(wrapper.find('.dialog-footer button').exists()).toBe(true)
  })

  it('negative: renders nothing at all while closed', () => {
    const wrapper = mountDialog({ open: false })

    expect(wrapper.find('[role="dialog"]').exists()).toBe(false)
    expect(wrapper.text()).toBe('')
  })

  it('moves focus into the dialog when it opens', async () => {
    const { hostWrapper } = await openHost()
    await flushPromises()

    expect(document.activeElement).toBe(hostWrapper.get('.dialog-close').element)
    expect(hostWrapper.find('[role="dialog"]').exists()).toBe(true)
  })

  it('Escape closes the dialog and returns focus to the opener', async () => {
    const { hostWrapper, opener } = await openHost()

    expect(document.activeElement).not.toBe(opener)
    await hostWrapper.get('[role="dialog"]').trigger('keydown', { key: 'Escape' })
    await flushPromises()

    expect(hostWrapper.find('[role="dialog"]').exists()).toBe(false)
    expect(document.activeElement).toBe(opener)
  })

  it('the close button closes the dialog and gives focus back', async () => {
    const { hostWrapper, opener } = await openHost()

    await hostWrapper.get('.dialog-close').trigger('click')
    await flushPromises()

    expect(hostWrapper.find('[role="dialog"]').exists()).toBe(false)
    expect(document.activeElement).toBe(opener)
  })

  it('Tab from the last control wraps to the first and Shift+Tab wraps back', async () => {
    const { hostWrapper } = await openHost()
    const dialog = hostWrapper.get('[role="dialog"]')
    const first = dialog.get('#inner-first')
    const last = dialog.get('#inner-last')

    ;(last.element as HTMLElement).focus()
    expect(document.activeElement).toBe(last.element)
    await last.trigger('keydown', { key: 'Tab' })
    expect(document.activeElement).toBe(dialog.get('.dialog-close').element)

    await dialog.get('.dialog-close').trigger('keydown', { key: 'Tab', shiftKey: true })
    expect(document.activeElement).toBe(last.element)
  })

  it('negative: clicking the backdrop does not close by default', async () => {
    const wrapper = mountDialog()

    await wrapper.get('.dialog-backdrop').trigger('click')

    expect(wrapper.emitted('close')).toBeUndefined()
    expect(wrapper.find('[role="dialog"]').exists()).toBe(true)
  })

  it('closes on a backdrop click only when that is explicitly enabled', async () => {
    const wrapper = mountDialog({ closeOnBackdrop: true })

    await wrapper.get('.dialog-backdrop').trigger('click')

    expect(wrapper.emitted('close')).toHaveLength(1)
    const openEvents = wrapper.emitted('update:open')
    expect(openEvents?.[openEvents.length - 1]).toEqual([false])
  })
})
