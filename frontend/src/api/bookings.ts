import { request, type RequestOptions } from './http'

export { ApiError, type UnavailableSeat } from './http'

export type BookingStatus = 'PENDING_PAYMENT' | 'CONFIRMED' | 'CANCELLED' | 'EXPIRED'

/** One booked seat as the booking API exposes it (req 4.5). */
export interface SeatOnBooking {
  seatId: number
  sectorName: string
  row: string
  number: number
  price: number
}

export interface Booking {
  id: number
  eventId: number
  customerName: string
  /** Owner id from the gateway-injected identity; null on bookings predating ownership. */
  customerId: number | null
  tickets: number
  status: BookingStatus
  amount: number
  expiresAt: string | null
  /** Booked seats; only present on seat-based bookings. */
  seats?: SeatOnBooking[]
}

export type PaymentStatus = 'SUCCESS' | 'DECLINED'

export interface PaymentResult {
  paymentId: number
  status: PaymentStatus
  amount: number
  cardLast4: string
  reason: string | null
}

/** Owner is not sent anymore: the gateway forwards the verified identity of the caller. */
export interface NewBooking {
  eventId: number
  /** Number of tickets without seat selection; mutually exclusive with `seats`. */
  tickets?: number
  /** Ids of the seats to book, 1 to 10 of them; mutually exclusive with `tickets`. */
  seats?: number[]
}

export interface CardDetails {
  cardNumber: string
  holderName: string
  expiry: string
  cvv: string
}

/** Shown for 5xx, unparseable bodies and network failures (N3). */
export const UNAVAILABLE_MESSAGE = 'Payments are temporarily unavailable'

function bookingRequest<T>(path: string, init: RequestInit = {}): Promise<T> {
  const options: RequestOptions = { ...init, unavailableMessage: UNAVAILABLE_MESSAGE }
  return request<T>(path, options)
}

function postJson(body: NewBooking | CardDetails): RequestInit {
  return {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  }
}

export function createBooking(booking: NewBooking): Promise<Booking> {
  return bookingRequest<Booking>('/api/bookings', postJson(booking))
}

/**
 * Books concrete seats (req 4.4). Like {@link createBooking} the customer name is not sent: the
 * gateway forwards the verified identity, so `customerName` stays client-side only. A 409 means
 * at least one seat is gone; its {@link UnavailableSeat} list is exposed on the rejected
 * {@link ApiError} so the caller can drop those seats from the selection.
 */
export function createBookingWithSeats(
  eventId: number,
  _customerName: string,
  seats: number[],
): Promise<Booking> {
  return bookingRequest<Booking>('/api/bookings', postJson({ eventId, seats }))
}

/** The calling customer's own bookings, newest first; legacy owner-less rows never appear. */
export function fetchMyBookings(): Promise<Booking[]> {
  return bookingRequest<Booking[]>('/api/bookings')
}

export function fetchBooking(id: number): Promise<Booking> {
  return bookingRequest<Booking>(`/api/bookings/${id}`)
}

export function payBooking(id: number, card: CardDetails): Promise<PaymentResult> {
  return bookingRequest<PaymentResult>(`/api/bookings/${id}/payments`, postJson(card))
}

export function cancelBooking(id: number): Promise<Booking> {
  return bookingRequest<Booking>(`/api/bookings/${id}/cancel`, { method: 'POST' })
}
