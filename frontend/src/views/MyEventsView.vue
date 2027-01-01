<script setup lang="ts">
/**
 * Organizer screen (req 7.1-7.4, dialogs on the kit since 10.1-10.3 of #260): the wide list from
 * `MyEvents` plus the two pieces it only emits about - the create/edit form and the cancel dialog,
 * both of which are `BaseDialog`s themselves and mount only while open. A "New event" opens an empty
 * form, an edit first loads the full event through `fetchMyEvent` because the list rows omit the
 * description, and a cancel hands the dialog the numbers it shows. After the form saved something or a
 * cancellation was accepted the list is remounted, so the organizer always sees the state the server
 * has - and the answer of the cancel is handed to `MyEvents` as a notice, so it is rendered inside
 * the row of the event that was cancelled instead of floating over the table (#324).
 */
import { ref } from 'vue'

import {
  ApiError,
  fetchMyEvent,
  MANAGEMENT_UNAVAILABLE_MESSAGE,
  type ManagedEvent,
  type OwnedEvent,
} from '../api/events'
import CancelEventDialog from '../components/CancelEventDialog.vue'
import EventForm from '../components/EventForm.vue'
import MyEvents from '../components/MyEvents.vue'

const EVENT_CANCELLED_MESSAGE = 'Event cancelled'

/** The shape of the `notice` prop of `MyEvents`, kept in sync with the row message of that list. */
interface EventNotice {
  eventId: number
  text: string
  tone: 'success' | 'error'
}

const listKey = ref(0)
const formKey = ref(0)
const formOpen = ref(false)
const formEvent = ref<ManagedEvent | null>(null)
const cancellingEvent = ref<OwnedEvent | null>(null)
const editLoadError = ref<string | null>(null)
const cancelNotice = ref<EventNotice | null>(null)

function openCreate(): void {
  editLoadError.value = null
  formEvent.value = null
  openForm()
}

async function onEdit(event: OwnedEvent): Promise<void> {
  editLoadError.value = null
  try {
    formEvent.value = await fetchMyEvent(event.id)
    openForm()
  } catch (reason: unknown) {
    editLoadError.value = messageOf(reason)
  }
}

function onCancel(event: OwnedEvent): void {
  cancellingEvent.value = event
}

function onSaved(): void {
  formOpen.value = false
  refreshList()
}

function onCancelled(): void {
  if (cancellingEvent.value !== null) {
    cancelNotice.value = {
      eventId: cancellingEvent.value.id,
      text: EVENT_CANCELLED_MESSAGE,
      tone: 'success',
    }
  }
  refreshList()
}

/** Bumping the key remounts `MyEvents`, which reloads the list when it mounts. */
function refreshList(): void {
  listKey.value += 1
}

function openForm(): void {
  formKey.value += 1
  formOpen.value = true
}

function messageOf(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return MANAGEMENT_UNAVAILABLE_MESSAGE
}
</script>

<template>
  <section class="my-events-view">
    <div class="toolbar">
      <button type="button" class="new-event" @click="openCreate">New event</button>
    </div>

    <p v-if="editLoadError !== null" class="error edit-load-error" role="alert">{{ editLoadError }}</p>

    <MyEvents :key="listKey" :notice="cancelNotice" @edit="onEdit" @cancel="onCancel" />

    <EventForm
      v-if="formOpen"
      :key="formKey"
      :event="formEvent"
      @saved="onSaved"
      @closed="formOpen = false"
    />

    <CancelEventDialog
      v-if="cancellingEvent !== null"
      :event="cancellingEvent"
      @cancelled="onCancelled"
      @closed="cancellingEvent = null"
    />
  </section>
</template>

<style scoped>
.toolbar {
  max-width: 72rem;
  margin: 0 auto;
  display: flex;
  justify-content: flex-end;
}

/* Last pre-redesign colors of the organizer screens are gone (#313): the error reads in the
   danger token, the spacing comes off the spacing scale. */
.error {
  color: var(--color-danger);
  max-width: 72rem;
  margin: var(--space-xs) auto;
}
</style>
