<script setup lang="ts">
/**
 * Presentational summary shared by the booking screens - two modes, one component (req 6.3, 4.5/6.5).
 *
 * `selection` renders the seats chosen on the seat map with a price per line and the running total:
 * the sticky side panel on desktop and the bottom bar on phones. It owns no state and no action of its
 * own - the customer's controls come through slots: `seat-actions` gets one line's seat (the remove
 * button), `below-seats` sits between the list and the total (clear all) and `actions` below the total
 * (reserve plus its messages). `expanded` is the phone affordance: while it is false the seat list,
 * the empty hint and the `below-seats` slot are hidden by a media query, so the bar shows only the
 * count, the total and the actions until the customer opens it.
 *
 * `booking` renders a placed reservation: id, status, expiry, the booked seats (sector, row, number)
 * and the total. Bookings created before seat selection carry no `seats`, so those fall back to the
 * legacy ticket-count line and never render an empty seat list.
 */
import { computed } from 'vue'

import { formatPln } from '../utils/formatPrice'
import type { Booking, SeatOnBooking } from '../api/bookings'

/**
 * The seats of a pre-booking selection, in the very shape the booking API exposes them
 * (`SeatOnBooking`), so one list template serves both the chosen seats and the booked ones.
 */
interface SelectionSeats {
  seats: SeatOnBooking[]
  total: number
}

interface BookingSummaryProps {
  booking?: Booking
  /** Seats chosen on the map with their total; renders the selection mode when given. */
  selection?: SelectionSeats
  /** Line shown instead of the list while nothing is selected. */
  emptyText?: string
  /** Whether the seat list is expanded; only consulted on phone widths. */
  expanded?: boolean
}

const props = withDefaults(defineProps<BookingSummaryProps>(), {
  booking: undefined,
  emptyText: 'Select seats on the map',
  expanded: true,
})

const seats = computed<SeatOnBooking[]>(() => props.booking?.seats ?? [])
const hasSeats = computed(() => seats.value.length > 0)
const legacyTickets = computed(
  () => `${props.booking?.tickets ?? 0} ${props.booking?.tickets === 1 ? 'ticket' : 'tickets'}`,
)

const selectionSeats = computed<SeatOnBooking[]>(() => props.selection?.seats ?? [])
const selectionCount = computed(() => {
  const count = selectionSeats.value.length
  return `${count} ${count === 1 ? 'seat' : 'seats'} selected`
})
</script>

<template>
  <section v-if="selection !== undefined" class="summary-panel" :class="{ 'is-collapsed': !expanded }">
    <p class="selection-count tabular-figures">{{ selectionCount }}</p>
    <p v-if="selectionSeats.length === 0" class="summary-empty">{{ emptyText }}</p>
    <ul v-else class="booking-seats">
      <li v-for="seat in selectionSeats" :key="seat.seatId" class="booking-seat selected-seat">
        <span class="booking-seat-sector">{{ seat.sectorName }}</span>
        <span class="booking-seat-row">Row {{ seat.row }}</span>
        <span class="booking-seat-number">Seat {{ seat.number }}</span>
        <span class="booking-seat-price tabular-figures">{{ formatPln(seat.price) }}</span>
        <slot name="seat-actions" :seat="seat" />
      </li>
    </ul>
    <div class="summary-extra">
      <slot name="below-seats" />
    </div>
    <p class="total tabular-figures">Total: {{ formatPln(selection.total) }}</p>
    <slot name="actions" />
  </section>

  <dl v-else-if="booking !== undefined" class="booking-summary">
    <dt>Reservation number</dt>
    <dd class="booking-id">{{ booking.id }}</dd>
    <dt>Status</dt>
    <dd class="booking-status">{{ booking.status }}</dd>
    <dt>Pay by</dt>
    <dd class="booking-expires">{{ booking.expiresAt ?? '-' }}</dd>
    <template v-if="hasSeats">
      <dt>Seats</dt>
      <dd>
        <ul class="booking-seats">
          <li v-for="seat in seats" :key="seat.seatId" class="booking-seat">
            <span class="booking-seat-sector">{{ seat.sectorName }}</span>
            <span class="booking-seat-row">Row {{ seat.row }}</span>
            <span class="booking-seat-number">Seat {{ seat.number }}</span>
          </li>
        </ul>
      </dd>
    </template>
    <template v-else>
      <dt>Tickets</dt>
      <dd class="booking-tickets">{{ legacyTickets }}</dd>
    </template>
    <dt>Total</dt>
    <dd class="booking-amount">{{ formatPln(booking.amount) }}</dd>
  </dl>
</template>

<style scoped>
.summary-panel {
  color: var(--color-text);
  display: flex;
  flex-direction: column;
  gap: var(--space-xs);
}

.selection-count {
  font-weight: 600;
  margin: 0;
}

.summary-empty {
  color: var(--color-text-muted);
  font-style: italic;
  margin: 0;
}

.booking-seats {
  list-style: none;
  margin: 0;
  max-height: 12rem;
  overflow-y: auto;
  padding: 0;
}

.booking-seat {
  align-items: center;
  display: flex;
  gap: var(--space-xs);
}

/*
 * Second half of the seat-selection feedback (issue #313, 12.1 of #260): the line for a seat slides
 * in from the map side in `--motion-fast`, so a pick is visible on the map and in the summary at the
 * same time. It runs when the row mounts and once only; the row keeps its remove button while it
 * animates, so clearing a seat is never held up by the animation (12.2).
 */
.selected-seat {
  animation: selected-seat-in var(--motion-fast) var(--easing-entrance);
  border-bottom: 1px solid var(--color-border-control);
  padding-block: var(--space-2xs);
}

@keyframes selected-seat-in {
  from {
    opacity: 0;
    transform: translateX(var(--space-xs));
  }
}

/* Reduced motion (12.3): the seat is in the list on the same frame it was selected. */
@media (prefers-reduced-motion: reduce) {
  .selected-seat {
    animation: none;
  }
}

.booking-seat-price {
  margin-left: auto;
}

.summary-extra:empty {
  display: none;
}

.total {
  border-top: 1px solid var(--color-border-control);
  font-weight: 600;
  margin: 0;
  padding-top: var(--space-xs);
}

.booking-summary {
  display: grid;
  gap: var(--space-2xs) var(--space-m);
  grid-template-columns: auto 1fr;
  margin: 0 0 var(--space-m);
}

.booking-summary dt {
  font-weight: 600;
}

.booking-summary dd {
  margin: 0;
}

.booking-seat-sector,
.booking-seat-row,
.booking-seat-number {
  color: var(--color-text);
}

/* Phone bottom bar: the collapsed panel keeps the count, the total and the actions only (6.3). */
@media (max-width: 30rem) {
  .is-collapsed .booking-seats,
  .is-collapsed .summary-empty,
  .is-collapsed .summary-extra {
    display: none;
  }
}
</style>
