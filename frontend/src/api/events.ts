import { request } from './http'

/** Event states as the event-service contract exposes them; the public list only ever yields `PUBLISHED` and `FINISHED`. */
export type EventStatus = 'DRAFT' | 'PUBLISHED' | 'CANCELLED' | 'FINISHED'

export interface Event {
  id: number
  name: string
  venue: string
  city: string
  description: string
  date: string
  status: EventStatus
  availableTickets: number
  price: number
}

export function fetchEvents(): Promise<Event[]> {
  return request<Event[]>('/api/events')
}
