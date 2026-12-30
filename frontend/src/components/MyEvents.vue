<script setup lang="ts">
/**
 * Organizer area (req 7.1/7.2/7.5): the events owned by the signed-in organizer, in the newest-first
 * order the event-service returns them - never re-sorted here. Rows carry the states the public
 * catalogue hides, so each status gets its own actions: a draft can be edited, published or deleted,
 * a published event edited or cancelled, a cancelled one only shows its reason and a finished one
 * has no actions at all. Publish and delete go through the typed API client and reload the list, so
 * the numbers shown are always the server's. Edit and cancel only emit - the form and dialog tasks
 * plug in their handlers, and until then their buttons stay disabled. Only a published event gets a
 * link to the door check-in screen (#256), because check-in is refused for every other state.
 *
 * The area is organizer-only: a signed-in customer never sees the list (7.5) and a `403` on the
 * organizer endpoint renders the same message instead of it.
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
import { useAuth } from '../composables/useAuth'

const NO_ACCESS_MESSAGE = 'You do not have access to the organizer area.'
const NO_REASON_MESSAGE = 'Cancelled without a reason'

const emit = defineEmits<{
  (e: 'edit', event: OwnedEvent): void
  (e: 'cancel', event: OwnedEvent): void
}>()

const { isOrganizer } = useAuth()
const instance = getCurrentInstance()

const events = ref<OwnedEvent[]>([])
const loading = ref(true)
const loadError = ref<string | null>(null)
const actionError = ref<string | null>(null)
const forbidden = ref(false)
const busyEventId = ref<number | null>(null)

const noAccess = computed(() => !isOrganizer.value || forbidden.value)
const busy = computed(() => busyEventId.value !== null)

async function load(): Promise<void> {
  loadError.value = null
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
    loadError.value = forbidden.value ? null : messageOf(reason)
  } finally {
    loading.value = false
  }
}

onMounted(load)

async function onPublishClick(event: OwnedEvent): Promise<void> {
  await runAction(event, async () => {
    await publishEvent(event.id)
  })
}

async function onDeleteClick(event: OwnedEvent): Promise<void> {
  await runAction(event, async () => {
    await deleteEvent(event.id)
  })
}

/** Runs one organizer call, then reloads the list so the row reflects what the server accepted. */
async function runAction(event: OwnedEvent, action: () => Promise<unknown>): Promise<void> {
  actionError.value = null
  busyEventId.value = event.id
  try {
    await action()
    await load()
  } catch (reason: unknown) {
    forbidden.value = isForbidden(reason)
    actionError.value = forbidden.value ? null : messageOf(reason)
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
      <p v-if="actionError" class="error action-error" role="alert">{{ actionError }}</p>
      <p v-if="loading" class="loading">Loading your events...</p>
      <p v-else-if="loadError" class="error load-error" role="alert">{{ loadError }}</p>
      <p v-else-if="events.length === 0" class="empty">You have no events yet.</p>

      <table v-else class="event-table">
        <thead>
          <tr>
            <th>Event</th>
            <th>Date</th>
            <th>Status</th>
            <th>Sold</th>
            <th>Available</th>
            <th>Actions</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="event in events" :key="event.id" class="event-row">
            <td class="event-name">{{ event.name }}</td>
            <td class="date">{{ event.startsAt }}</td>
            <td class="status">{{ event.status }}</td>
            <td class="sold">{{ event.soldTickets }}</td>
            <td class="available">{{ event.availableTickets }}</td>
            <td class="actions">
              <template v-if="event.status === 'DRAFT'">
                <button type="button" class="edit" :disabled="!handled('onEdit')" @click="onEditClick(event)">Edit</button>
                <button type="button" class="publish" :disabled="busy" @click="onPublishClick(event)">Publish</button>
                <button type="button" class="delete" :disabled="busy" @click="onDeleteClick(event)">Delete</button>
              </template>
              <template v-else-if="event.status === 'PUBLISHED'">
                <button type="button" class="edit" :disabled="!handled('onEdit')" @click="onEditClick(event)">Edit</button>
                <button type="button" class="cancel" :disabled="!handled('onCancel')" @click="onCancelClick(event)">Cancel</button>
                <RouterLink class="check-in" :to="`/my-events/${event.id}/check-in`">Check-in</RouterLink>
              </template>
              <span v-else-if="event.status === 'CANCELLED'" class="cancel-reason">{{ reasonOf(event) }}</span>
              <span v-else class="no-actions">No actions</span>
            </td>
          </tr>
        </tbody>
      </table>
    </template>
  </section>
</template>

<style scoped>
.my-events {
  max-width: 720px;
  margin: 0 auto;
}

.event-table {
  width: 100%;
  border-collapse: collapse;
}

.event-table th,
.event-table td {
  text-align: left;
  padding: 0.5rem;
  border-bottom: 1px solid #ddd;
}

.actions button + button {
  margin-left: 0.25rem;
}

.check-in {
  margin-left: 0.75rem;
}

.cancel-reason {
  font-style: italic;
}

.no-access {
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
}

.error {
  color: #b00020;
}

.no-access-message {
  color: #b00020;
  font-weight: 600;
}
</style>
