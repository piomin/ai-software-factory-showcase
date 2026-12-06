import { request } from './http'

export interface Event {
  id: number
  name: string
  venue: string
  date: string
  availableTickets: number
  price: number
}

export function fetchEvents(): Promise<Event[]> {
  return request<Event[]>('/api/events')
}

/** One published event by id; 404 for unknown or unpublished events (Problem Details). */
export function fetchEvent(id: number): Promise<Event> {
  return request<Event>(`/api/events/${id}`)
}
