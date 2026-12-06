<script setup lang="ts">
/**
 * Presentational summary of one reservation (req 4.5/6.5): id, status, expiry, the booked seats
 * (sector, row and number) and the total. Bookings created before seat selection carry no `seats`,
 * so those fall back to the legacy ticket-count line and never render an empty seat list.
 */
import { computed } from 'vue'

import { formatPln } from '../utils/formatPrice'
import type { Booking, SeatOnBooking } from '../api/bookings'

interface BookingSummaryProps {
  booking: Booking
}

const props = defineProps<BookingSummaryProps>()

const seats = computed<SeatOnBooking[]>(() => props.booking.seats ?? [])
const hasSeats = computed(() => seats.value.length > 0)
const legacyTickets = computed(() => `${props.booking.tickets} ${props.booking.tickets === 1 ? 'ticket' : 'tickets'}`)
</script>

<template>
  <dl class="booking-summary">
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
.booking-summary {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
  margin: 0 0 1rem;
}

.booking-summary dt {
  font-weight: 600;
}

.booking-summary dd {
  margin: 0;
}

.booking-seats {
  list-style: none;
  padding: 0;
  margin: 0;
}

.booking-seat {
  display: flex;
  gap: 0.75rem;
}
</style>
