import { request, type RequestOptions } from './http'

export { ApiError } from './http'

export type BookingStatus = 'PENDING_PAYMENT' | 'CONFIRMED' | 'CANCELLED' | 'EXPIRED'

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
  tickets: number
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
