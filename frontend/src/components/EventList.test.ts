import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'

import EventList from './EventList.vue'
import { router } from '../router'
import type { Event } from '../api/events'

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

type ListProps = { events?: Event[]; loading?: boolean; error?: string | null }

function mountList(props: ListProps) {
  return mount(EventList, { props, global: { plugins: [router] } })
}

describe('EventList', () => {
  it('renders events when loaded', async () => {
    const mockEvents: Event[] = [
      { id: 1, name: 'Rock Fest 2025', venue: 'Main Stadium', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-06-15', status: 'PUBLISHED', availableTickets: 5000, price: 50 },
      { id: 2, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-07-20', status: 'PUBLISHED', availableTickets: 200, price: 129.99 },
    ]

    const wrapper = mountList({ events: mockEvents })

    expect(wrapper.text()).toContain('Rock Fest 2025')
    expect(wrapper.text()).toContain('Main Stadium')
    expect(wrapper.text()).toContain('Jazz Evening')
    expect(wrapper.text()).toContain('Blue Note Club')
  })

  it('renders the formatted PLN price for each event', async () => {
    const mockEvents: Event[] = [
      { id: 1, name: 'Rock Fest 2025', venue: 'Main Stadium', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-06-15', status: 'PUBLISHED', availableTickets: 5000, price: 50 },
      { id: 2, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-07-20', status: 'PUBLISHED', availableTickets: 200, price: 129.99 },
    ]

    const wrapper = mountList({ events: mockEvents })

    const text = normalize(wrapper.text())
    expect(text).toContain('50,00 zł')
    expect(text).toContain('129,99 zł')
  })

  it('renders zero price as 0,00 zł', async () => {
    const mockEvents: Event[] = [
      { id: 1, name: 'Free Festival', venue: 'City Square', city: 'Warsaw', description: 'Doors open at 19:00.', date: '2025-08-01', status: 'PUBLISHED', availableTickets: 1000, price: 0 },
    ]

    const wrapper = mountList({ events: mockEvents })

    expect(normalize(wrapper.text())).toContain('0,00 zł')
  })

  it('links every event to its booking page', async () => {
    const mockEvents: Event[] = [
      { id: 1, name: 'Rock Fest 2025', venue: 'Main Stadium', city: 'Krakow', description: 'Three days of rock.', date: '2025-06-15', status: 'PUBLISHED', availableTickets: 5000, price: 50 },
      { id: 7, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Gdansk', description: 'An evening of jazz.', date: '2025-07-20', status: 'PUBLISHED', availableTickets: 200, price: 129.99 },
    ]

    const wrapper = mountList({ events: mockEvents })
    const links = wrapper.findAll('.book-link')

    expect(links).toHaveLength(2)
    expect(links[1]?.text()).toBe('Book')
    expect(links[0]?.attributes('href')).toBe('/book/1')
    expect(links[1]?.attributes('href')).toBe('/book/7')
  })

  it('links every event to its seat map', async () => {
    const mockEvents: Event[] = [
      { id: 1, name: 'Rock Fest 2025', venue: 'Main Stadium', city: 'Krakow', description: 'Three days of rock.', date: '2025-06-15', status: 'PUBLISHED', availableTickets: 5000, price: 50 },
      { id: 7, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Gdansk', description: 'An evening of jazz.', date: '2025-07-20', status: 'PUBLISHED', availableTickets: 200, price: 129.99 },
    ]

    const wrapper = mountList({ events: mockEvents })
    const links = wrapper.findAll('.seats-link')

    expect(links).toHaveLength(2)
    expect(links[0]?.text()).toBe('Choose seats')
    expect(links[0]?.attributes('href')).toBe('/events/1/seats')
    expect(links[1]?.attributes('href')).toBe('/events/7/seats')
  })

  it('renders empty state when no events', async () => {
    const wrapper = mountList({ events: [] })

    expect(wrapper.text()).toContain('No events available')
  })

  it('renders error state when fetch fails', async () => {
    const wrapper = mountList({ error: 'Network error' })

    expect(wrapper.text()).toContain('Error')
    expect(wrapper.text()).toContain('Network error')
  })

  it('shows retry button on error', async () => {
    const wrapper = mountList({ error: 'Network error' })

    const retryButton = wrapper.find('button')
    expect(retryButton.exists()).toBe(true)
    expect(retryButton.text()).toBe('Retry')
  })

  it('emits retry event when retry button is clicked', async () => {
    const wrapper = mountList({ error: 'Network error' })

    await wrapper.find('button').trigger('click')

    expect(wrapper.emitted('retry')).toBeTruthy()
  })
})
