<script setup lang="ts">
/**
 * The artwork column of the auth screens (issue #301, req 9.1-9.2 of #260). It shows one generated
 * {@link EventPoster} for a *fixed* event so the picture is stable across reloads, chosen
 * deterministically from the catalogue (lowest id) rather than by arrival order.
 *
 * The artwork is decoration around the real form, so its failure must never reach the customer: when
 * `fetchEvents` reports an `ApiError` or the network is down, or the catalogue is empty, it quietly
 * falls back to a static default poster that needs no request. Nothing here throws upward or blocks
 * a submit - the form beside it is completely independent.
 */
import { onMounted, ref } from 'vue'

import { fetchEvents, type Event } from '../api/events'
import EventPoster from './ui/EventPoster.vue'

/** Fixed, fetch-free id hashed by `posterDesign`; used whenever there is no event to feature. */
const DEFAULT_POSTER_ID = 'doors-open-featured'

/** Deterministic, order-independent pick so the same catalogue always yields the same poster. */
function pickFeatured(events: Event[]): Event | null {
  if (events.length === 0) {
    return null
  }
  return events.reduce((lowest, event) => (event.id < lowest.id ? event : lowest), events[0] as Event)
}

const featured = ref<Event | null>(null)

onMounted(async () => {
  try {
    featured.value = pickFeatured(await fetchEvents())
  } catch {
    featured.value = null
  }
})
</script>

<template>
  <aside class="auth-artwork" data-testid="auth-artwork" :data-state="featured !== null ? 'featured' : 'default'" :aria-hidden="featured !== null ? undefined : 'true'">
    <EventPoster
      class="auth-artwork__poster"
      :event-id="featured !== null ? String(featured.id) : DEFAULT_POSTER_ID"
      :name="featured !== null ? featured.name : ''"
      size="hero"
    />
    <p v-if="featured !== null" class="auth-artwork__caption">Featuring {{ featured.name }}</p>
  </aside>
</template>

<style scoped>
.auth-artwork {
  align-items: center;
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
  margin-inline: auto;
  width: min(100%, calc(var(--space-3xl) * 5));
}

.auth-artwork__poster {
  width: 100%;
}

.auth-artwork__caption {
  color: var(--color-text-muted);
  font-size: 0.875rem;
  margin: 0;
  text-align: center;
}
</style>
