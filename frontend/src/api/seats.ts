import { request } from './http'

/** Seat states as the event-service contract exposes them. */
export type SeatStatus = 'FREE' | 'HELD' | 'SOLD'

export interface SeatSector {
  id: number
  name: string
  price: number
}

export interface Seat {
  id: number
  sectorId: number
  sectorName: string
  row: string
  number: number
  status: SeatStatus
  price: number
}

export interface SeatMap {
  eventId: number
  sectors: SeatSector[]
  seats: Seat[]
}

/** The whole seating plan of an event in a single response, up to 2000 seats (no pagination). */
export function fetchSeatMap(eventId: number): Promise<SeatMap> {
  return request<SeatMap>(`/api/events/${eventId}/seats`)
}
