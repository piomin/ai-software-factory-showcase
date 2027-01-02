<script setup lang="ts">
/**
 * My tickets screen (req 4.1-4.3 of #214, paper-ticket redesign 8.1-8.4 of #260): every ticket of
 * one own confirmed reservation as a `TicketStub` with an `EventPoster` thumbnail, event name,
 * formatted day and wall-clock time (Assumption 4 keeps the ticket's time handling), venue, city
 * and status in the body, and the seat plus the QR on the tear-off stub. Only VALID tickets carry
 * a QR, rendered in the browser from the ticket code alone (Assumption 5) at a size the door
 * scanner can read at a 360 px viewport (8.2); USED and VOID tickets get a diagonal "Used"/"Void"
 * stamp over the paper, their status as text, and no QR - a dead credential can never be scanned
 * by accident, and never by colour alone either (8.3).
 *
 * A 404 (unknown id or a reservation of someone else) and a 401 are rendered as a friendly
 * not-found state and never reveal that the id exists (3.4); 409 "Booking Not Confirmed" and
 * other 4xx show the server detail; 5xx and network failures show the client's unavailable
 * message. All of them render through the kit `LoadError`, whose `Try again` button repeats the very
 * same fetch (#324, req 8.1/8.3 of #261) and which hides that button for the 4xx answers a repeated
 * call cannot change. `@media print` rules in `assets/print.css` put one ticket per page without
 * navigation in black on white (8.4).
 */
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import {
  ApiError,
  fetchBookingTickets,
  UNAVAILABLE_MESSAGE,
  type BookingTicket,
  type TicketEvent,
} from '../api/tickets'
import { isRetryableError } from '../api/http'
import TicketQr from '../components/TicketQr.vue'
import EventPoster from '../components/ui/EventPoster.vue'
import LoadError from '../components/ui/LoadError.vue'
import TicketStub from '../components/ui/TicketStub.vue'
import { formatEventDate, formatTicketStatus } from '../utils/format'

import '../assets/print.css'

const NOT_FOUND_MESSAGE = 'We couldn\'t find those tickets'
const TICKETS_UNAVAILABLE = UNAVAILABLE_MESSAGE

/** Square QR edge; >= 200 px keeps the symbol scannable on a 360 px phone (req 8.2 of #260). */
const QR_SIZE_PX = 240

const route = useRoute()
const bookingId = Number(route.params.id)

const tickets = ref<BookingTicket[]>([])
const loading = ref(true)
const errorMessage = ref<string | null>(null)
/** Whether the last failure was a 5xx or a network failure, the only ones worth a `Try again`. */
const loadRetryable = ref(true)

onMounted(loadTickets)

/** Fetches the tickets of this reservation; also the retry target behind `Try again` (#324). */
async function loadTickets(): Promise<void> {
  loading.value = true
  errorMessage.value = null
  try {
    tickets.value = await fetchBookingTickets(bookingId)
  } catch (reason: unknown) {
    loadRetryable.value = isRetryableError(reason)
    errorMessage.value = messageOf(reason)
  } finally {
    loading.value = false
  }
}

/** Only VALID tickets are live credentials; anything else is stamped and never renders a QR. */
function isScannable(ticket: BookingTicket): boolean {
  return ticket.status === 'VALID'
}

/** Status labels are text, not colour only (8.3); they come from the shared formatters (#263). */
function statusLabel(status: string): string {
  return formatTicketStatus(status)
}

/** Event day through the shared formatter plus wall-clock start; either part may be null. */
function formatWhen(event: TicketEvent): string {
  const day = event.date === null ? null : formatEventDate(event.date)
  const time = formatTime(event.startsAt)
  const parts = [day, time].filter((part: string | null): part is string => part !== null)
  return parts.length > 0 ? parts.join(' · ') : '-'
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
    <LoadError
      v-else-if="errorMessage !== null"
      :message="errorMessage"
      :retryable="loadRetryable"
      @retry="loadTickets"
    />

    <template v-else>
      <button type="button" class="print-button" @click="printTickets">Print tickets</button>
      <p v-if="tickets.length === 0" class="empty">This reservation has no tickets yet.</p>

      <TicketStub
        v-for="ticket in tickets"
        :key="ticket.code"
        orientation="vertical"
        class="ticket-card"
        :class="{ 'ticket-card--cancelled': !isScannable(ticket) }"
        :data-status="ticket.status.toLowerCase()"
      >
        <div class="ticket-main">
          <div class="ticket-head">
            <EventPoster
              :event-id="String(ticket.event.id)"
              :name="ticket.event.name"
              size="thumbnail"
            />
            <h3 class="ticket-event-name">{{ ticket.event.name }}</h3>
          </div>

          <dl class="ticket-details">
            <dt>Venue</dt>
            <dd class="ticket-venue">{{ ticket.event.venue }}</dd>
            <dt>City</dt>
            <dd class="ticket-city">{{ ticket.event.city }}</dd>
            <dt>Date</dt>
            <dd class="ticket-when">{{ formatWhen(ticket.event) }}</dd>
            <dt>Status</dt>
            <dd class="ticket-status">{{ statusLabel(ticket.status) }}</dd>
          </dl>

          <span
            v-if="!isScannable(ticket)"
            class="ticket-cancel-stamp"
            data-testid="ticket-cancel-stamp"
            aria-hidden="true"
          >{{ statusLabel(ticket.status) }}</span>
        </div>

        <template #stub>
          <p v-if="ticket.seat !== null" class="ticket-seat">
            <span class="seat-caption">Seat</span>
            <span class="seat-value">{{ ticket.seat }}</span>
          </p>

          <div v-if="isScannable(ticket)" class="ticket-qr-wrap">
            <TicketQr :code="ticket.code" :size="QR_SIZE_PX" />
          </div>
          <p v-else class="ticket-not-scannable">
            This ticket is {{ statusLabel(ticket.status).toLowerCase() }} and can no longer be scanned.
          </p>
        </template>
      </TicketStub>

      <RouterLink class="back-link" :to="`/my-reservations/${bookingId}`">
        Back to reservation
      </RouterLink>
    </template>
  </section>
</template>

<style scoped>
/* The shell (#279) sizes the column from route meta, so no page max-width here. */
.print-button {
  cursor: pointer;
  margin-bottom: var(--space-m);
}

.ticket-card + .ticket-card {
  margin-top: var(--space-l);
}

.ticket-main {
  position: relative;
}

.ticket-head {
  align-items: center;
  display: flex;
  gap: var(--space-s);
}

.ticket-event-name {
  font-family: var(--font-heading);
  margin: 0;
  min-width: 0;
}

.ticket-details {
  display: grid;
  gap: var(--space-2xs) var(--space-s);
  grid-template-columns: auto 1fr;
  margin: var(--space-s) 0 0;
  min-width: 0;
}

.ticket-details dt {
  font-weight: 600;
}

.ticket-details dd {
  margin: 0;
  overflow-wrap: anywhere;
}

.ticket-status {
  font-weight: 600;
}

/* A stamp, not a tint: readable in black and white, and the status is text elsewhere anyway. */
.ticket-cancel-stamp {
  border: 3px solid var(--color-background);
  border-radius: var(--radius-s);
  color: var(--color-background);
  font-family: var(--font-heading);
  font-size: 1.75rem;
  font-weight: 700;
  letter-spacing: 0.12em;
  opacity: 0.8;
  padding: var(--space-2xs) var(--space-s);
  pointer-events: none;
  position: absolute;
  right: var(--space-2xs);
  text-transform: uppercase;
  top: 50%;
  transform: rotate(-12deg) translateY(-50%);
}

.ticket-seat {
  font-variant-numeric: tabular-nums;
  margin: 0;
  text-align: center;
}

.seat-caption {
  font-weight: 600;
  margin-right: var(--space-2xs);
}

.seat-value {
  font-weight: 700;
}

.ticket-qr-wrap {
  display: flex;
  justify-content: center;
  margin-top: var(--space-xs);
}

.ticket-not-scannable {
  font-style: italic;
  margin: var(--space-xs) 0 0;
  text-align: center;
}
</style>
