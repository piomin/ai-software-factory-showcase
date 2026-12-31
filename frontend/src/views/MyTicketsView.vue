<script setup lang="ts">
/**
 * My tickets screen (req 4.1-4.3 of #214): every ticket of one own confirmed reservation as a
 * card with event name, venue, city, date/time, seat (when the booking was seat-based) and a
 * textual status badge. Only VALID tickets carry a QR code, rendered in the browser from the
 * ticket code alone (Assumption 5); USED and VOID tickets are labelled in text - never by colour
 * only - and render no QR, so a dead credential can never be mistaken for a live one (4.2).
 *
 * A 404 (unknown id or a reservation of someone else) and a 401 are rendered as a friendly
 * not-found state and never reveal that the id exists (3.4); 409 "Booking Not Confirmed" and
 * other 4xx show the server detail; 5xx and network failures show the client's unavailable
 * message. `@media print` rules in `assets/print.css` put one ticket per page and hide the nav.
 */
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import {
  ApiError,
  fetchBookingTickets,
  UNAVAILABLE_MESSAGE,
  type BookingTicket,
  type TicketEvent,
  type TicketStatus,
} from '../api/tickets'
import TicketQr from '../components/TicketQr.vue'

import '../assets/print.css'

const NOT_FOUND_MESSAGE = 'We couldn\'t find those tickets'
const TICKETS_UNAVAILABLE = UNAVAILABLE_MESSAGE

const route = useRoute()
const bookingId = Number(route.params.id)

const tickets = ref<BookingTicket[]>([])
const loading = ref(true)
const errorMessage = ref<string | null>(null)

onMounted(async () => {
  loading.value = true
  try {
    tickets.value = await fetchBookingTickets(bookingId)
  } catch (reason: unknown) {
    errorMessage.value = messageOf(reason)
  } finally {
    loading.value = false
  }
})

/** Status labels are text, not colour only (4.2). */
const STATUS_LABELS: Record<TicketStatus, string> = {
  VALID: 'Valid',
  USED: 'Used',
  VOID: 'Void',
}

function statusLabel(status: TicketStatus): string {
  return STATUS_LABELS[status]
}

/** Event day plus wall-clock start; either part may be null on the contract, never both guessed. */
function formatWhen(event: TicketEvent): string {
  const time = formatTime(event.startsAt)
  const parts = [event.date, time].filter((part: string | null): part is string => part !== null)
  return parts.length > 0 ? parts.join(' ') : '-'
}

function formatTime(startsAt: string | null): string | null {
  if (startsAt === null) {
    return null
  }
  const wallClock = startsAt.includes('T') ? startsAt.slice(startsAt.indexOf('T') + 1) : startsAt
  return wallClock.slice(0, 5)
}

function messageOf(reason: unknown): string {
  if (reason instanceof ApiError && (reason.status === 401 || reason.status === 404)) {
    return NOT_FOUND_MESSAGE
  }
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return TICKETS_UNAVAILABLE
}

function printTickets(): void {
  window.print()
}
</script>

<template>
  <section class="my-tickets">
    <h2>Tickets</h2>

    <p v-if="loading" class="loading">Loading tickets...</p>
    <p v-else-if="errorMessage" class="error load-error" role="alert">{{ errorMessage }}</p>

    <template v-else>
      <button type="button" class="print-button" @click="printTickets">Print tickets</button>
      <p v-if="tickets.length === 0" class="empty">This reservation has no tickets yet.</p>

      <article v-for="ticket in tickets" :key="ticket.code" class="ticket-card">
        <h3 class="ticket-event-name">{{ ticket.event.name }}</h3>
        <dl class="ticket-details">
          <dt>Venue</dt>
          <dd class="ticket-venue">{{ ticket.event.venue }}</dd>
          <dt>City</dt>
          <dd class="ticket-city">{{ ticket.event.city }}</dd>
          <dt>Date</dt>
          <dd class="ticket-when">{{ formatWhen(ticket.event) }}</dd>
          <template v-if="ticket.seat !== null">
            <dt>Seat</dt>
            <dd class="ticket-seat">{{ ticket.seat }}</dd>
          </template>
          <dt>Status</dt>
          <dd>
            <span class="ticket-status-badge" :class="`status-${ticket.status.toLowerCase()}`">
              {{ statusLabel(ticket.status) }}
            </span>
          </dd>
        </dl>

        <TicketQr v-if="ticket.status === 'VALID'" :code="ticket.code" />
        <p v-else class="ticket-not-scannable">
          This ticket is {{ statusLabel(ticket.status).toLowerCase() }} and can no longer be scanned.
        </p>
      </article>

      <RouterLink class="back-link" :to="`/my-reservations/${bookingId}`">
        Back to reservation
      </RouterLink>
    </template>
  </section>
</template>

<style scoped>
.my-tickets {
  max-width: 560px;
  margin: 0 auto;
}

.print-button {
  cursor: pointer;
  margin-bottom: 1rem;
}

.ticket-card {
  border: 1px solid #ddd;
  border-radius: 0.5rem;
  padding: 1rem;
  margin-bottom: 1rem;
}

.ticket-event-name {
  margin: 0 0 0.75rem;
}

.ticket-details {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
  margin: 0;
}

.ticket-details dt {
  font-weight: 600;
}

.ticket-details dd {
  margin: 0;
}

.ticket-status-badge {
  border: 1px solid currentcolor;
  border-radius: 0.25rem;
  padding: 0.1rem 0.4rem;
  font-size: 0.85rem;
}

.status-valid {
  color: #1b7f3a;
}

.status-used {
  color: #6a6a6a;
}

.status-void {
  color: #b00020;
}

.ticket-not-scannable {
  margin: 0.75rem 0 0;
  font-style: italic;
}

.error {
  color: #b00020;
}
</style>
