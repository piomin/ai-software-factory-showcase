<script setup lang="ts">
/**
 * Create/edit form of the organizer area (req 7.3/7.4, redesigned for 10.2 of #260). It opens as
 * its own `BaseDialog`, so the list stays behind it and Escape or the close button dismiss it
 * without saving. The fields are grouped into three sections - "About", "Place and time" and
 * "Tickets" - and a live preview beside them shows the generated `EventPoster` and an event-card
 * summary (name, formatted date, venue/city, price) that follows every keystroke; the poster is
 * hashed from the id plus the typed name, so even a brand-new draft visibly re-draws.
 *
 * Everything the organizer can fix locally is checked before any request - one understandable
 * message per invalid field, shown once the form was submitted - and whatever the server decides
 * comes back as Problem Details: a `400` names the offending field in its `errors` map, so that
 * message is rendered next to the field, while any other rejection (capacity below what is sold, a
 * frozen price, an outage) is shown as an error banner. The `EventInput` payload itself is
 * unchanged.
 *
 * Editing a `PUBLISHED` event that already sold tickets keeps the price read-only, because the
 * price customers booked at is binding from the first reservation on (req 4.5); the unchanged price
 * is still sent so the rest of the event can be edited. The future-date rule is a client-side check
 * only where it applies (create and editing a draft, which still has to be publishable) - a
 * published event may already have started, and then the server is the one that speaks.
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
import { formatEventDate, formatPln, formatTimeOfDay } from '../utils/format'
import BaseDialog from './ui/BaseDialog.vue'
import EventPoster from './ui/EventPoster.vue'
import FormField from './ui/FormField.vue'
import TextInput from './ui/TextInput.vue'
import Textarea from './ui/Textarea.vue'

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
 * Price and capacity are kept as text so an unfinished or rejected value ("10.", "-5") stays
 * exactly as typed while the validation below decides what to say about it.
 */
const price = ref<string>(props.event === null ? '' : String(props.event.price))
const capacity = ref<string>(props.event === null ? '' : String(props.event.capacity))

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

const previewName = computed(() => (name.value.trim() === '' ? 'Your event name' : name.value.trim()))
const previewDate = computed(
  () => `${formatEventDate(startsAt.value.slice(0, 10))} · ${formatTimeOfDay(startsAt.value)}`,
)
const previewPlace = computed(
  () =>
    `${venue.value.trim() === '' ? 'Venue' : venue.value.trim()} · ` +
    `${city.value.trim() === '' ? 'City' : city.value.trim()}`,
)
const previewPrice = computed(() =>
  priceError.value === null ? formatPln(Number(priceText.value)) : formatPln(0),
)
/** An unsaved event has no id yet, so its preview poster hashes from this stable stand-in instead. */
const previewPosterId = computed(() => (props.event === null ? 'new-event' : String(props.event.id)))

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

/** `aria-describedby` for the native controls, mirroring what the kit fields wire up automatically. */
function describedBy(error: string | null, inputId: string): string | undefined {
  return error === null ? undefined : `${inputId}-error`
}

/** Trims an ISO date-time down to what a `datetime-local` input can hold (`YYYY-MM-DDTHH:mm`). */
function startsAtOf(event: ManagedEvent | null): string {
  return event === null ? '' : event.startsAt.slice(0, 16)
}
</script>

<template>
  <BaseDialog
    :open="true"
    :title="editing ? 'Edit event' : 'New event'"
    close-label="Close the form without saving"
    @close="emit('closed')"
  >
    <div class="event-form">
      <p v-if="formError !== null" class="error form-error" role="alert">{{ formError }}</p>

      <form novalidate :aria-label="editing ? 'Edit event' : 'New event'" @submit.prevent="onSubmit">
        <fieldset class="fieldset">
          <legend>About</legend>

          <FormField id="event-name" label="Name" :error="visibleNameError" required>
            <TextInput v-model="name" name="name" />
          </FormField>

          <FormField id="event-description" label="Description" :error="visibleDescriptionError">
            <Textarea v-model="description" name="description" rows="4" />
          </FormField>
        </fieldset>

        <fieldset class="fieldset">
          <legend>Place and time</legend>

          <FormField id="event-venue" label="Venue" :error="visibleVenueError" required>
            <TextInput v-model="venue" name="venue" />
          </FormField>

          <FormField id="event-city" label="City" :error="visibleCityError" required>
            <TextInput v-model="city" name="city" />
          </FormField>

          <FormField id="event-starts-at" label="Date and time" :error="visibleStartsAtError" required>
            <input
              id="event-starts-at"
              v-model="startsAt"
              name="startsAt"
              type="datetime-local"
              :aria-invalid="visibleStartsAtError !== null ? 'true' : undefined"
              :aria-describedby="describedBy(visibleStartsAtError, 'event-starts-at')"
            />
          </FormField>
        </fieldset>

        <fieldset class="fieldset">
          <legend>Tickets</legend>

          <FormField
            id="event-price"
            label="Price (PLN)"
            :hint="priceFrozen ? 'The price is frozen while tickets are sold, so it cannot be changed.' : undefined"
            :error="visiblePriceError"
            required
          >
            <input
              id="event-price"
              v-model="price"
              name="price"
              type="number"
              min="0"
              step="0.01"
              :readonly="priceFrozen"
              :aria-invalid="visiblePriceError !== null ? 'true' : undefined"
              :aria-describedby="describedBy(visiblePriceError, 'event-price')"
            />
          </FormField>

          <FormField id="event-capacity" label="Capacity" :error="visibleCapacityError" required>
            <input
              id="event-capacity"
              v-model="capacity"
              name="capacity"
              type="number"
              min="1"
              step="1"
              :aria-invalid="visibleCapacityError !== null ? 'true' : undefined"
              :aria-describedby="describedBy(visibleCapacityError, 'event-capacity')"
            />
          </FormField>
        </fieldset>

        <div class="form-actions">
          <button type="submit" class="save" :disabled="pending">
            {{ editing ? 'Save changes' : 'Create event' }}
          </button>
          <button type="button" class="close" @click="emit('closed')">Cancel</button>
        </div>
      </form>

      <aside class="preview" aria-label="Event preview">
        <p class="preview-heading">Preview</p>
        <EventPoster class="preview-poster" :event-id="previewPosterId" :name="previewName" size="card" />
        <div class="preview-card">
          <p class="preview-name">{{ previewName }}</p>
          <p class="preview-date">{{ previewDate }}</p>
          <p class="preview-place">{{ previewPlace }}</p>
          <p class="preview-price">{{ previewPrice }}</p>
        </div>
      </aside>
    </div>
  </BaseDialog>
</template>

<style scoped>
.event-form {
  display: flex;
  flex-direction: column;
  gap: var(--space-m);
}

/* Fieldsets and the preview are token-skinned like the rest of the redesign (#313): the light-theme
   borders and 4px radii this form carried from before #260 are gone. */
.fieldset {
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
  margin: 0 0 var(--space-s);
  padding: var(--space-s);
}

.fieldset legend {
  font-weight: 600;
  padding: 0 var(--space-2xs);
}

.fieldset input[type='datetime-local'],
.fieldset input[type='number'] {
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  font-size: 1rem;
  padding: var(--space-xs);
}

.error {
  color: var(--color-danger);
}

.form-actions button + button {
  margin-left: var(--space-xs);
}

.preview {
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  display: flex;
  flex-direction: column;
  gap: var(--space-xs);
  padding: var(--space-s);
}

.preview-heading {
  font-weight: 600;
  margin: 0;
}

.preview-poster {
  max-width: 20rem;
}

.preview-card {
  display: flex;
  flex-direction: column;
  gap: var(--space-3xs);
}

.preview-card p {
  margin: 0;
}

.preview-name {
  font-weight: 600;
}

.preview-date,
.preview-place {
  color: var(--color-text-muted);
  font-size: 0.875rem;
}
</style>
