<script setup lang="ts">
/**
 * Organizer area (req 7.1/7.2/7.5, redesigned for 10.1 of #260): the events owned by the signed-in
 * organizer, in the newest-first order the event-service returns them - never re-sorted here - as a
 * wide kit `DataTable`. Every row shows a generated `EventPoster` thumbnail, the start as readable
 * text (#263 formatters, never a raw ISO string), a `StatusBadge` and a sold-vs-capacity bar built
 * from `soldTickets`/`capacity`; a capacity of zero renders a 0 % bar instead of dividing by it.
 * Rows carry the states the public catalogue hides, so each status keeps its own actions: a draft
 * can be edited, published or deleted, a published event edited or cancelled, a cancelled one only
 * shows its reason and a finished one has no actions at all. Publish and delete go through the typed
 * API client and reload the list, so the numbers shown are always the server's. While one of them is
 * outstanding its button says so (`Publishing...` / `Deleting...`) and the answer - accepted or
 * refused - is rendered inside the row it belongs to, never in a message floating above the table
 * (#324). Edit and cancel only emit - the form and dialog plug in their handlers, and until then
 * their buttons stay disabled. Only a published event gets a link to the door check-in screen
 * (#256), because check-in is refused for every other state.
 *
 * The area is organizer-only: a signed-in customer never sees the list (7.5) and a `403` on the
 * organizer endpoint renders the same message instead of it. A 5xx or a network failure while
 * loading renders the kit `LoadError` with `Try again` (#324); every 4xx - the no-access answer to a
 * `403` included - is shown without that button, because repeating the call cannot change it.
 */
import { computed, getCurrentInstance, onMounted, ref } from 'vue'

import {
  ApiError,
  deleteEvent,
  fetchMyEvents,
  MANAGEMENT_UNAVAILABLE_MESSAGE,
  publishEvent,
  type OwnedEvent,
} from '../api/events'
import { isRetryableError } from '../api/http'
import { useAuth } from '../composables/useAuth'
import { formatEventDate, formatTimeOfDay } from '../utils/format'
import DataTable from './ui/DataTable.vue'
import EventPoster from './ui/EventPoster.vue'
import LoadError from './ui/LoadError.vue'
import StatusBadge from './ui/StatusBadge.vue'

const NO_ACCESS_MESSAGE = 'You do not have access to the organizer area.'
const NO_REASON_MESSAGE = 'Cancelled without a reason'
const PUBLISHED_MESSAGE = 'Event published'
const DELETED_MESSAGE = 'Event deleted'

/** One row per owned event; the cells read the event back through `eventOf`. */
const COLUMNS: Array<{ key: string; header: string; align?: 'start' | 'end' }> = [
  { key: 'poster', header: '' },
  { key: 'event', header: 'Event' },
  { key: 'date', header: 'Date' },
  { key: 'status', header: 'Status' },
  { key: 'tickets', header: 'Tickets sold' },
  { key: 'actions', header: 'Actions' },
]

interface DataTableRowLike {
  [column: string]: unknown
}

/** One-line answer to an organizer action, rendered in the row of the event it is about. */
interface EventNotice {
  eventId: number
  text: string
  tone: 'success' | 'error'
}

const props = withDefaults(
  defineProps<{
    /** Outcome of an action the parent runs itself, e.g. the cancel dialog of the view (#324). */
    notice?: EventNotice | null
  }>(),
  { notice: null },
)

const emit = defineEmits<{
  (e: 'edit', event: OwnedEvent): void
  (e: 'cancel', event: OwnedEvent): void
}>()

const { isOrganizer } = useAuth()
const instance = getCurrentInstance()

const events = ref<OwnedEvent[]>([])
const loading = ref(true)
const loadError = ref<string | null>(null)
/** Whether the last load failure was a 5xx or a network failure, the only ones worth repeating. */
const loadRetryable = ref(true)
/** The answer to publish/delete, kept until the next action so it can sit in its own row. */
const actionNotice = ref<EventNotice | null>(null)
const forbidden = ref(false)
const busyEventId = ref<number | null>(null)

const noAccess = computed(() => !isOrganizer.value || forbidden.value)
const busy = computed(() => busyEventId.value !== null)
const rows = computed(() => events.value.map((event) => ({ event })))
/** An event the list no longer holds - a deleted draft - can only be reported above the table. */
const strayNotice = computed<EventNotice | null>(() => {
  const notice = actionNotice.value ?? props.notice
  if (notice === null || events.value.some((event) => event.id === notice.eventId)) {
    return null
  }
  return notice
})

/** Classes of the above-table message: the danger styling of an error, the success one otherwise. */
const strayClasses = computed(() =>
  strayNotice.value?.tone === 'error' ? 'error action-error' : 'success action-message',
)

async function load(): Promise<void> {
  loadError.value = null
  actionNotice.value = null
  if (!isOrganizer.value) {
    loading.value = false
    events.value = []
    return
  }
  loading.value = true
  try {
    events.value = await fetchMyEvents()
  } catch (reason: unknown) {
    forbidden.value = isForbidden(reason)
    loadRetryable.value = isRetryableError(reason)
    loadError.value = forbidden.value ? null : messageOf(reason)
  } finally {
    loading.value = false
  }
}

onMounted(load)

async function onPublishClick(event: OwnedEvent): Promise<void> {
  await runAction(event, PUBLISHED_MESSAGE, async () => {
    await publishEvent(event.id)
  })
}

async function onDeleteClick(event: OwnedEvent): Promise<void> {
  await runAction(event, DELETED_MESSAGE, async () => {
    await deleteEvent(event.id)
  })
}

/**
 * Runs one organizer call, then reloads the list so the row reflects what the server accepted; the
 * answer - accepted or refused - is reported in the row of that one event (#324).
 */
async function runAction(event: OwnedEvent, successText: string, action: () => Promise<unknown>): Promise<void> {
  actionNotice.value = null
  busyEventId.value = event.id
  try {
    await action()
    await load()
    actionNotice.value = { eventId: event.id, text: successText, tone: 'success' }
  } catch (reason: unknown) {
    forbidden.value = isForbidden(reason)
    actionNotice.value = forbidden.value
      ? null
      : { eventId: event.id, text: messageOf(reason), tone: 'error' }
  } finally {
    busyEventId.value = null
  }
}

function onEditClick(event: OwnedEvent): void {
  emit('edit', event)
}

function onCancelClick(event: OwnedEvent): void {
  emit('cancel', event)
}

/**
 * Whether a parent already listens for `edit` / `cancel`. Declared emits never reach `attrs`, so the
 * raw vnode props are consulted: without a handler the button renders disabled instead of doing
 * nothing silently.
 */
function handled(prop: 'onEdit' | 'onCancel'): boolean {
  const vnodeProps = instance?.vnode.props as Record<string, unknown> | null | undefined
  return vnodeProps?.[prop] !== undefined
}

function eventOf(row: DataTableRowLike): OwnedEvent {
  return row.event as OwnedEvent
}

/** The message shown inside this row: our own answer first, otherwise the one the parent hands in. */
function noticeOf(event: OwnedEvent): EventNotice | null {
  if (actionNotice.value !== null && actionNotice.value.eventId === event.id) {
    return actionNotice.value
  }
  if (props.notice !== null && props.notice.eventId === event.id) {
    return props.notice
  }
  return null
}

function successOf(event: OwnedEvent): string | null {
  const notice = noticeOf(event)
  return notice?.tone === 'success' ? notice.text : null
}

function errorOf(event: OwnedEvent): string | null {
  const notice = noticeOf(event)
  return notice?.tone === 'error' ? notice.text : null
}

function busyFor(event: OwnedEvent): boolean {
  return busyEventId.value === event.id
}

function dateOf(event: OwnedEvent): string {
  return `${formatEventDate(event.startsAt.slice(0, 10))} · ${formatTimeOfDay(event.startsAt)}`
}

/** Filled share of the capacity bar; an event with no capacity is shown as an empty bar, never NaN. */
function soldPercent(event: OwnedEvent): number {
  if (event.capacity <= 0) {
    return 0
  }
  return Math.min(100, Math.round((event.soldTickets / event.capacity) * 100))
}

function reasonOf(event: OwnedEvent): string {
  return event.cancelReason ?? NO_REASON_MESSAGE
}

function isForbidden(reason: unknown): boolean {
  return reason instanceof ApiError && reason.status === 403
}

function messageOf(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return MANAGEMENT_UNAVAILABLE_MESSAGE
}
</script>

<template>
  <section class="my-events">
    <h2>My events</h2>

    <div v-if="noAccess" class="no-access" role="alert">
      <p class="no-access-message">{{ NO_ACCESS_MESSAGE }}</p>
    </div>

    <template v-else>
      <p v-if="loading" class="loading">Loading your events...</p>
      <LoadError
        v-else-if="loadError !== null"
        :message="loadError"
        :retryable="loadRetryable"
        @retry="load"
      />
      <template v-else>
        <p v-if="strayNotice !== null" :class="strayClasses" role="status">{{ strayNotice.text }}</p>
        <p v-if="events.length === 0" class="empty">You have no events yet.</p>

        <DataTable v-else class="events-table" :columns="COLUMNS" :rows="rows" caption="Your events">
          <template #cell-poster="{ row }">
            <EventPoster
              :event-id="String(eventOf(row).id)"
              :name="eventOf(row).name"
              size="thumbnail"
            />
          </template>

          <template #cell-event="{ row }">
            <span class="event-name">{{ eventOf(row).name }}</span>
          </template>

          <template #cell-date="{ row }">
            <span class="date">{{ dateOf(eventOf(row)) }}</span>
          </template>

          <template #cell-status="{ row }">
            <StatusBadge class="status" :status="eventOf(row).status" />
          </template>

          <template #cell-tickets="{ row }">
            <div class="capacity-cell">
              <div
                class="capacity-bar"
                role="img"
                :aria-label="`${eventOf(row).soldTickets} of ${eventOf(row).capacity} tickets sold`"
              >
                <span class="capacity-bar-fill" :style="{ width: `${soldPercent(eventOf(row))}%` }" />
              </div>
              <p class="capacity-text">
                <span class="sold">{{ eventOf(row).soldTickets }}</span>
                of
                <span class="capacity">{{ eventOf(row).capacity }}</span>
                sold ·
                <span class="available">{{ eventOf(row).availableTickets }}</span>
                available
              </p>
            </div>
          </template>

          <template #cell-actions="{ row }">
            <div class="actions">
              <p v-if="errorOf(eventOf(row)) !== null" class="error action-error" role="alert">
                {{ errorOf(eventOf(row)) }}
              </p>
              <p v-else-if="successOf(eventOf(row)) !== null" class="success action-message" role="status">
                {{ successOf(eventOf(row)) }}
              </p>
              <template v-if="eventOf(row).status === 'DRAFT'">
                <button type="button" class="edit" :disabled="!handled('onEdit')" @click="onEditClick(eventOf(row))">Edit</button>
                <button type="button" class="publish" :disabled="busy" :aria-busy="busyFor(eventOf(row)) ? 'true' : undefined" @click="onPublishClick(eventOf(row))">
                  {{ busyFor(eventOf(row)) ? 'Publishing...' : 'Publish' }}
                </button>
                <button type="button" class="delete" :disabled="busy" :aria-busy="busyFor(eventOf(row)) ? 'true' : undefined" @click="onDeleteClick(eventOf(row))">
                  {{ busyFor(eventOf(row)) ? 'Deleting...' : 'Delete' }}
                </button>
              </template>
              <template v-else-if="eventOf(row).status === 'PUBLISHED'">
                <button type="button" class="edit" :disabled="!handled('onEdit')" @click="onEditClick(eventOf(row))">Edit</button>
                <button type="button" class="cancel" :disabled="!handled('onCancel')" @click="onCancelClick(eventOf(row))">Cancel</button>
                <RouterLink class="check-in" :to="`/my-events/${eventOf(row).id}/check-in`">Check-in</RouterLink>
              </template>
              <span v-else-if="eventOf(row).status === 'CANCELLED'" class="cancel-reason">{{ reasonOf(eventOf(row)) }}</span>
              <span v-else class="no-actions">No actions</span>
            </div>
          </template>
        </DataTable>
      </template>
    </template>
  </section>
</template>

<style scoped>
.my-events {
  margin: 0 auto;
  max-width: 72rem;
}

.events-table {
  width: 100%;
}

.capacity-cell {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
  min-width: 8rem;
}

/* Sold-vs-capacity bar: track and fill are surface and success tokens, no light-theme leftovers (#313). */
.capacity-bar {
  background-color: var(--color-surface-raised);
  border-radius: var(--radius-xs);
  height: var(--space-xs);
  overflow: hidden;
}

.capacity-bar-fill {
  background-color: var(--color-success);
  display: block;
  height: 100%;
}

.capacity-text {
  font-size: 0.8125rem;
  margin: 0;
  white-space: nowrap;
}

.actions button + button {
  margin-left: var(--space-2xs);
}

.check-in {
  margin-left: var(--space-s);
}

.cancel-reason {
  font-style: italic;
}

.no-access {
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-xs);
  padding: var(--space-m);
}

.error {
  color: var(--color-danger);
}

.success {
  color: var(--color-success);
}

.actions .action-error,
.actions .action-message {
  margin: 0 0 var(--space-2xs);
  max-width: 12rem;
}

.no-access-message {
  color: var(--color-danger);
  font-weight: 600;
}
</style>
