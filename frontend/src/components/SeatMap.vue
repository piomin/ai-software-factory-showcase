<script setup lang="ts">
/**
 * Seat map screen (req 3.2/3.3, 6.1-6.4): renders every sector with its price and all its seats
 * grouped by row. Each seat is a real button so it is keyboard reachable; status is conveyed with a
 * distinct symbol and a text marker (and the accessible label) so it never depends on colour alone
 * (3.2). Free seats toggle the selection, held and sold seats are rendered disabled (6.3). The
 * summary lists the selected seats, their total and a reserve action that is disabled for 0 or more
 * than 10 seats; a 409 from the booking shows the server message plus the conflicting seats and
 * reloads the map (3.3/6.4). Once the reservation is placed, {@link BookingSummary} shows the status,
 * expiry, booked seats and total, reading the authoritative copy back from the booking API (4.5/6.5).
 */
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'

import { useSeatMap } from '../composables/useSeatMap'
import { fetchBooking, type Booking } from '../api/bookings'
import { formatPln } from '../utils/formatPrice'
import BookingSummary from './BookingSummary.vue'
import type { Seat, SeatStatus } from '../api/seats'

const route = useRoute()
const eventId = Number(route.params.eventId)

const {
  sectors,
  seats,
  loading,
  loadError,
  selectedSeats,
  total,
  canReserve,
  reserving,
  reserveError,
  unavailableSeats,
  created,
  load,
  isSelected,
  toggleSeat,
  reserve,
} = useSeatMap(eventId)

const customerName = ref('')

/** Authoritative copy of the booking shown in the confirmation; starts from the created one. */
const confirmation = ref<Booking | null>(null)

const STATUS_LABEL: Record<SeatStatus, string> = {
  FREE: 'Free',
  HELD: 'Held',
  SOLD: 'Sold',
}

const STATUS_SYMBOL: Record<SeatStatus, string> = {
  FREE: '\u25CB',
  HELD: '\u25D0',
  SOLD: '\u25CF',
}

/** Sectors with their seats grouped, in order, into rows for rendering. */
const layout = computed(() =>
  sectors.value.map((sector) => {
    const rows = new Map<string, Seat[]>()
    for (const seat of seats.value) {
      if (seat.sectorId !== sector.id) {
        continue
      }
      const bucket = rows.get(seat.row)
      if (bucket === undefined) {
        rows.set(seat.row, [seat])
      } else {
        bucket.push(seat)
      }
    }
    return { sector, rows: [...rows.entries()].map(([row, rowSeats]) => ({ row, seats: rowSeats })) }
  }),
)

function seatLabel(seat: Seat): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number}, ${STATUS_LABEL[seat.status]}, ${formatPln(seat.price)}`
}

function unavailableLabel(seat: { sectorName: string; row: string; number: number; status: string }): string {
  return `${seat.sectorName}, Row ${seat.row}, Seat ${seat.number} (${seat.status})`
}

function onSeatClick(seat: Seat): void {
  toggleSeat(seat)
}

async function onReserve(): Promise<void> {
  const placed = await reserve(customerName.value)
  if (placed === null) {
    return
  }
  confirmation.value = placed
  try {
    confirmation.value = await fetchBooking(placed.id)
  } catch {
    // The confirmation keeps the booking returned by the reservation call.
  }
}
</script>

<template>
  <section class="seat-map">
    <h2>Choose seats</h2>

    <p v-if="loading" class="loading">Loading seat map...</p>
    <template v-else-if="loadError">
      <p class="error load-error" role="alert">Error: {{ loadError }}</p>
      <button class="retry" type="button" @click="load">Retry</button>
    </template>

    <template v-else>
      <p v-if="reserveError" class="error reserve-error" role="alert">{{ reserveError }}</p>
      <ul v-if="unavailableSeats.length > 0" class="unavailable-seats" role="alert">
        <li v-for="seat in unavailableSeats" :key="`u-${seat.id}`" class="unavailable-seat">
          {{ unavailableLabel(seat) }}
        </li>
      </ul>

      <div class="map-header">
        <button class="refresh" type="button" :disabled="loading" @click="load">Refresh</button>
      </div>

      <div v-if="created === null">
        <div v-for="group in layout" :key="group.sector.id" class="sector">
          <h3 class="sector-header">
            <span class="sector-name">{{ group.sector.name }}</span>
            <span class="sector-price">{{ formatPln(group.sector.price) }}</span>
          </h3>
          <div v-for="row in group.rows" :key="row.row" class="seat-row">
            <span class="row-label">Row {{ row.row }}</span>
            <button
              v-for="seat in row.seats"
              :key="seat.id"
              class="seat"
              :class="`seat--${seat.status.toLowerCase()}`"
              type="button"
              :disabled="seat.status !== 'FREE'"
              :aria-pressed="isSelected(seat.id)"
              :aria-label="seatLabel(seat)"
              @click="onSeatClick(seat)"
              @keydown.enter.prevent="onSeatClick(seat)"
              @keydown.space.prevent="onSeatClick(seat)"
            >
              <span class="seat-symbol" aria-hidden="true">{{ STATUS_SYMBOL[seat.status] }}</span>
              <span class="seat-number">{{ seat.number }}</span>
              <span class="seat-status">{{ STATUS_LABEL[seat.status] }}</span>
            </button>
          </div>
        </div>

        <aside class="summary">
          <h3>Selection</h3>
          <ul class="selected-seats">
            <li v-for="seat in selectedSeats" :key="seat.id" class="selected-seat">
              <span class="selected-sector">{{ seat.sectorName }}</span>
              <span class="selected-row">Row {{ seat.row }}</span>
              <span class="selected-number">Seat {{ seat.number }}</span>
              <span class="selected-price">{{ formatPln(seat.price) }}</span>
            </li>
          </ul>
          <p class="total">Total: {{ formatPln(total) }}</p>

          <label for="customer-name">Customer name</label>
          <input id="customer-name" v-model="customerName" name="customerName" type="text" />

          <button
            class="reserve"
            type="button"
            :disabled="!canReserve || reserving"
            @click="onReserve"
          >
            Reserve seats
          </button>
        </aside>
      </div>

      <section v-else-if="confirmation !== null" class="confirmation">
        <h3>Reservation placed</h3>
        <BookingSummary :booking="confirmation" />
        <RouterLink class="reservation-link" :to="`/bookings/${confirmation.id}`">View reservation</RouterLink>
      </section>
    </template>
  </section>
</template>

<style scoped>
.seat-map {
  max-width: 900px;
  margin: 0 auto;
}

.map-header {
  margin-bottom: 1rem;
}

.sector {
  margin-bottom: 1.5rem;
}

.sector-header {
  display: flex;
  justify-content: space-between;
  gap: 1rem;
  margin-bottom: 0.5rem;
}

.seat-row {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  margin-bottom: 0.25rem;
}

.row-label {
  min-width: 4rem;
  font-weight: 600;
}

.seat {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  min-width: 3rem;
  padding: 0.25rem 0.5rem;
  border: 2px solid #444;
  border-radius: 4px;
  background: #fff;
  cursor: pointer;
}

.seat:disabled {
  cursor: not-allowed;
}

.seat--free {
  border-color: #1b7f3a;
}

.seat--held {
  border-color: #b58900;
  background: #fff7e0;
}

.seat--sold {
  border-color: #888;
  background: #e6e6e6;
  color: #666;
}

.seat-status {
  font-size: 0.65rem;
  text-transform: uppercase;
}

.summary {
  margin-top: 1.5rem;
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
}

.selected-seats {
  list-style: none;
  padding: 0;
  margin: 0 0 0.5rem;
}

.selected-seat {
  display: flex;
  gap: 0.75rem;
}

.total {
  font-weight: 600;
}

.unavailable-seats {
  color: #b00020;
}

.error {
  color: #b00020;
}

.confirmation {
  padding: 1rem;
  border: 1px solid #1b7f3a;
  border-radius: 4px;
}

.confirmation dd {
  margin: 0;
}
</style>
