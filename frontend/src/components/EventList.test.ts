import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import EventList from './EventList.vue'
import { router } from '../router'
import type { Event } from '../api/events'
import { formatEventDate } from '../utils/format'

const normalize = (text: string) => text.replace(/\u00A0/g, ' ')

type ListProps = { events?: Event[]; loading?: boolean; error?: string | null }

function mountList(props: ListProps) {
  return mount(EventList, { props, global: { plugins: [router] } })
}

function event(overrides: Partial<Event> & Pick<Event, 'id' | 'name'>): Event {
  return {
    venue: 'Main Stadium',
    city: 'Warsaw',
    description: 'Doors open at 19:00.',
    date: '2099-06-15',
    status: 'PUBLISHED',
    availableTickets: 5000,
    price: 50,
    ...overrides,
  }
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

  it('features the nearest upcoming event as a hero with a large poster, date and city', async () => {
    const mockEvents: Event[] = [
      event({ id: 3, name: 'Later Show', date: '2099-08-20', city: 'Gdansk' }),
      event({ id: 1, name: 'Nearest Gig', venue: 'Blue Note Club', city: 'Krakow', date: '2099-06-15' }),
      event({ id: 2, name: 'Old Show', date: '2020-01-10' }),
    ]

    const wrapper = mountList({ events: mockEvents })

    const hero = wrapper.get('[data-testid="event-hero"]')
    expect(hero.text()).toContain('Nearest Gig')
    expect(hero.text()).toContain(formatEventDate('2099-06-15'))
    expect(hero.text()).toContain('Krakow')
    expect(hero.text()).toContain('Blue Note Club')
    expect(hero.get('[data-testid="event-poster"]').attributes('data-size')).toBe('hero')

    // The hero event is not repeated in the grid; the remaining two are, oldest first.
    expect(wrapper.findAll('.event-card')).toHaveLength(2)
    expect(wrapper.get('.event-card').text()).toContain('Old Show')
  })

  it('shows the poster of every grid card and its venue, city and formatted date', async () => {
    const mockEvents: Event[] = [
      event({ id: 2, name: 'Jazz Evening', venue: 'Blue Note Club', city: 'Gdansk', date: '2025-07-20' }),
    ]

    const wrapper = mountList({ events: mockEvents })
    const card = wrapper.get('.event-card')

    expect(card.find('[data-testid="event-poster"]').exists()).toBe(true)
    expect(card.text()).toContain('Blue Note Club')
    expect(card.text()).toContain('Gdansk')
    expect(card.text()).toContain(formatEventDate('2025-07-20'))
  })

  it('links the hero action to the booking route', async () => {
    const wrapper = mountList({ events: [event({ id: 9, name: 'Nearest Gig' })] })

    const action = wrapper.get('[data-testid="event-hero"] .book-link')
    expect(action.text()).toBe('Book')
    expect(action.attributes('href')).toBe('/book/9')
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

  it('links each grid card to the event page', async () => {
    const mockEvents: Event[] = [
      event({ id: 1, name: 'Rock Fest 2025', date: '2025-06-15' }),
      event({ id: 7, name: 'Jazz Evening', date: '2025-07-20' }),
    ]

    const wrapper = mountList({ events: mockEvents })
    const links = wrapper.findAll('.event-card .event-link')

    expect(links).toHaveLength(2)
    expect(links[0]?.attributes('href')).toBe('/events/1')
    expect(links[1]?.attributes('href')).toBe('/events/7')
  })

  it('marks low availability below the fixed threshold and normal availability at it', async () => {
    const mockEvents: Event[] = [
      event({ id: 1, name: 'Nearly Gone', availableTickets: 19, date: '2025-06-15' }),
      event({ id: 2, name: 'Just Enough', availableTickets: 20, date: '2025-07-20' }),
    ]

    const wrapper = mountList({ events: mockEvents })
    const cards = wrapper.findAll('.event-card')

    expect(cards[0]?.attributes('data-availability')).toBe('low')
    expect(cards[0]?.text()).toContain('Only 19 tickets left')
    expect(cards[0]?.find('.low-availability').exists()).toBe(true)
    expect(cards[1]?.attributes('data-availability')).toBe('ok')
    expect(cards[1]?.text()).toContain('20 tickets available')
    expect(cards[1]?.find('.low-availability').exists()).toBe(false)
  })

  it('marks sold-out events and renders no booking action for them', async () => {
    const mockEvents: Event[] = [
      event({ id: 1, name: 'Sold Out Show', availableTickets: 0, date: '2025-06-15' }),
    ]

    const wrapper = mountList({ events: mockEvents })
    const card = wrapper.get('.event-card')

    expect(card.attributes('data-availability')).toBe('sold-out')
    expect(card.text()).toContain('Sold out')
    expect(card.find('.book-link').exists()).toBe(false)
    expect(card.find('.seats-link').exists()).toBe(false)
  })

  it('marks finished events and renders no booking action for them', async () => {
    const mockEvents: Event[] = [
      event({ id: 1, name: 'Last Year', status: 'FINISHED', date: '2025-06-15' }),
    ]

    const wrapper = mountList({ events: mockEvents })
    const card = wrapper.get('.event-card')

    expect(card.attributes('data-availability')).toBe('finished')
    expect(card.text()).toContain('Finished')
    expect(card.find('.book-link').exists()).toBe(false)
    expect(card.find('.seats-link').exists()).toBe(false)
  })

  it('renders no booking action on the hero when the featured event is sold out', async () => {
    const wrapper = mountList({ events: [event({ id: 4, name: 'Fully Booked', availableTickets: 0 })] })

    const hero = wrapper.get('[data-testid="event-hero"]')
    expect(hero.attributes('data-availability')).toBe('sold-out')
    expect(hero.text()).toContain('Sold out')
    expect(hero.find('.book-link').exists()).toBe(false)
    expect(hero.get('.event-link').attributes('href')).toBe('/events/4')
  })

  it('shows the loading skeleton while events are loading', async () => {
    const wrapper = mountList({ loading: true })

    expect(wrapper.find('[role="status"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('Loading events')
    expect(wrapper.find('.event-grid').exists()).toBe(false)
  })

  it('renders empty state when no events', async () => {
    const wrapper = mountList({ events: [] })

    expect(wrapper.text()).toContain('No events available')
  })

  it('renders error state when fetch fails', async () => {
    const wrapper = mountList({ error: 'Network error' })

    expect(wrapper.text()).toContain('Error')
    expect(wrapper.text()).toContain('Network error')
    expect(wrapper.find('[role="alert"]').exists()).toBe(true)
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
