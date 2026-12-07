<script setup lang="ts">
/**
 * Create/edit form of the organizer area (req 7.3/7.4). Everything the organizer can fix locally is
 * checked before any request - one understandable message per invalid field, shown once the form was
 * submitted - and whatever the server decides comes back as Problem Details: a `400` names the
 * offending field in its `errors` map, so that message is rendered next to the field, while any other
 * rejection (capacity below what is sold, a frozen price, an outage) is shown as an error banner.
 *
 * Editing a `PUBLISHED` event that already sold tickets keeps the price read-only, because the price
 * customers booked at is binding from the first reservation on (req 4.5); the unchanged price is still
 * sent so the rest of the event can be edited. The future-date rule is a client-side check only where
 * it applies (create and editing a draft, which still has to be publishable) - a published event may
 * already have started, and then the server is the one that speaks.
 */
import { computed, ref } from 'vue'

import {
  ApiError,
  createEvent,
  MANAGEMENT_UNAVAILABLE_MESSAGE,
  updateEvent,
  type EventInput,
  type ManagedEvent,
} from '../api/events'

const NAME_MAX = 200
const DESCRIPTION_MAX = 4000
/** Fields the server may name in the `errors` map of a 400 problem. */
const FIELD_NAMES = ['name', 'description', 'venue', 'city', 'startsAt', 'price', 'capacity'] as const

const props = withDefaults(defineProps<{ event?: ManagedEvent | null }>(), { event: null })

const emit = defineEmits<{
  (e: 'saved', event: ManagedEvent): void
  (e: 'closed'): void
}>()

const name = ref(props.event?.name ?? '')
const description = ref(props.event?.description ?? '')
const venue = ref(props.event?.venue ?? '')
const city = ref(props.event?.city ?? '')
const startsAt = ref(startsAtOf(props.event))
/**
 * `v-model` on a `type="number"` input hands Vue a parsed number (or the raw text when it is not one),
 * so both are read back through `text` below instead of assuming a string.
 */
const price = ref<string | number>(props.event === null ? '' : String(props.event.price))
const capacity = ref<string | number>(props.event === null ? '' : String(props.event.capacity))

const submitted = ref(false)
const pending = ref(false)
const serverFieldErrors = ref<Record<string, string>>({})
const formError = ref<string | null>(null)

const editing = computed(() => props.event !== null)
/** A created or drafted event still has to be publishable, so its start must lie in the future. */
const requiresFutureStart = computed(() => !editing.value || props.event?.status === 'DRAFT')
const priceFrozen = computed(
  () => props.event !== null && props.event.status === 'PUBLISHED' && props.event.soldTickets > 0,
)

const nameError = computed(() => {
  const value = name.value.trim()
  if (value === '') {
    return 'Name is required'
  }
  return value.length > NAME_MAX ? `Name must be at most ${NAME_MAX} characters` : null
})
const descriptionError = computed(() =>
  description.value.length > DESCRIPTION_MAX
    ? `Description must be at most ${DESCRIPTION_MAX} characters`
    : null,
)
const venueError = computed(() => (venue.value.trim() === '' ? 'Venue is required' : null))
const cityError = computed(() => (city.value.trim() === '' ? 'City is required' : null))
const startsAtError = computed(() => {
  if (startsAt.value === '') {
    return 'Date and time are required'
  }
  if (requiresFutureStart.value && new Date(startsAt.value).getTime() <= Date.now()) {
    return 'The event must start in the future'
  }
  return null
})
const priceText = computed(() => String(price.value).trim())
const capacityText = computed(() => String(capacity.value).trim())

const priceError = computed(() => {
  const raw = priceText.value
  if (raw === '') {
    return 'Price is required'
  }
  const value = Number(raw)
  if (!Number.isFinite(value)) {
    return 'Price must be a number'
  }
  return value < 0 ? 'Price must be 0 or more' : null
})
const capacityError = computed(() => {
  const raw = capacityText.value
  if (raw === '') {
    return 'Capacity is required'
  }
  const value = Number(raw)
  if (!Number.isInteger(value)) {
    return 'Capacity must be a whole number'
  }
  return value < 1 ? 'Capacity must be at least 1' : null
})
const invalid = computed(() =>
  [nameError, descriptionError, venueError, cityError, startsAtError, priceError, capacityError].some(
    (error) => error.value !== null,
  ),
)

const visibleNameError = computed(() => shown(nameError, 'name'))
const visibleDescriptionError = computed(() => shown(descriptionError, 'description'))
const visibleVenueError = computed(() => shown(venueError, 'venue'))
const visibleCityError = computed(() => shown(cityError, 'city'))
const visibleStartsAtError = computed(() => shown(startsAtError, 'startsAt'))
const visiblePriceError = computed(() => shown(priceError, 'price'))
const visibleCapacityError = computed(() => shown(capacityError, 'capacity'))

async function onSubmit(): Promise<void> {
  if (pending.value) {
    return
  }
  submitted.value = true
  serverFieldErrors.value = {}
  formError.value = null
  if (invalid.value) {
    return
  }
  const eventId = props.event?.id ?? null
  const input: EventInput = {
    name: name.value.trim(),
    description: description.value.trim(),
    venue: venue.value.trim(),
    city: city.value.trim(),
    startsAt: startsAt.value,
    price: Number(priceText.value),
    capacity: Number(capacityText.value),
  }
  pending.value = true
  try {
    const saved = eventId === null ? await createEvent(input) : await updateEvent(eventId, input)
    emit('saved', saved)
  } catch (reason: unknown) {
    applyFailure(reason)
  } finally {
    pending.value = false
  }
}

/**
 * Routes a rejection: a validation problem names its fields in `fieldErrors` and each message belongs
 * under that field, everything else - a frozen price, a conflict, an outage - has no field to point at
 * and is shown as a banner.
 */
function applyFailure(reason: unknown): void {
  if (!(reason instanceof ApiError)) {
    formError.value = MANAGEMENT_UNAVAILABLE_MESSAGE
    return
  }
  const mapped: Record<string, string> = {}
  const unassigned: string[] = []
  for (const [field, message] of Object.entries(reason.fieldErrors)) {
    if ((FIELD_NAMES as readonly string[]).includes(field)) {
      mapped[field] = message
    } else {
      unassigned.push(message)
    }
  }
  serverFieldErrors.value = mapped
  if (unassigned.length > 0) {
    formError.value = unassigned[0]
  } else if (Object.keys(mapped).length === 0) {
    formError.value = reason.detail
  }
}

function shown(local: { value: string | null }, field: string): string | null {
  const fromServer = serverFieldErrors.value[field]
  return fromServer ?? (submitted.value ? local.value : null)
}

/** Trims an ISO date-time down to what a `datetime-local` input can hold (`YYYY-MM-DDTHH:mm`). */
function startsAtOf(event: ManagedEvent | null): string {
  return event === null ? '' : event.startsAt.slice(0, 16)
}
</script>

<template>
  <section class="event-form">
    <h2>{{ editing ? 'Edit event' : 'New event' }}</h2>
    <form novalidate :aria-label="editing ? 'Edit event' : 'New event'" @submit.prevent="onSubmit">
      <p v-if="formError !== null" class="error form-error" role="alert">{{ formError }}</p>

      <div class="field">
        <label for="event-name">Name</label>
        <input id="event-name" v-model="name" name="name" type="text" />
        <p v-if="visibleNameError !== null" class="error name-error">{{ visibleNameError }}</p>
      </div>

      <div class="field">
        <label for="event-description">Description</label>
        <textarea id="event-description" v-model="description" name="description" rows="4" />
        <p v-if="visibleDescriptionError !== null" class="error description-error">
          {{ visibleDescriptionError }}
        </p>
      </div>

      <div class="field">
        <label for="event-venue">Venue</label>
        <input id="event-venue" v-model="venue" name="venue" type="text" />
        <p v-if="visibleVenueError !== null" class="error venue-error">{{ visibleVenueError }}</p>
      </div>

      <div class="field">
        <label for="event-city">City</label>
        <input id="event-city" v-model="city" name="city" type="text" />
        <p v-if="visibleCityError !== null" class="error city-error">{{ visibleCityError }}</p>
      </div>

      <div class="field">
        <label for="event-starts-at">Date and time</label>
        <input id="event-starts-at" v-model="startsAt" name="startsAt" type="datetime-local" />
        <p v-if="visibleStartsAtError !== null" class="error starts-at-error">{{ visibleStartsAtError }}</p>
      </div>

      <div class="field">
        <label for="event-price">Price (PLN)</label>
        <input
          id="event-price"
          v-model="price"
          name="price"
          type="number"
          min="0"
          step="0.01"
          :readonly="priceFrozen"
        />
        <p v-if="priceFrozen" class="hint price-hint">
          The price is frozen while tickets are sold, so it cannot be changed.
        </p>
        <p v-if="visiblePriceError !== null" class="error price-error">{{ visiblePriceError }}</p>
      </div>

      <div class="field">
        <label for="event-capacity">Capacity</label>
        <input id="event-capacity" v-model="capacity" name="capacity" type="number" min="1" step="1" />
        <p v-if="visibleCapacityError !== null" class="error capacity-error">
          {{ visibleCapacityError }}
        </p>
      </div>

      <div class="form-actions">
        <button type="submit" class="save" :disabled="pending">
          {{ editing ? 'Save changes' : 'Create event' }}
        </button>
        <button type="button" class="close" @click="emit('closed')">Cancel</button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.event-form {
  max-width: 32rem;
  margin: 1.5rem auto 0;
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  margin-bottom: 0.75rem;
}

.error {
  color: #b00020;
}

.hint {
  color: #555;
  font-style: italic;
}

.form-actions button + button {
  margin-left: 0.5rem;
}
</style>
