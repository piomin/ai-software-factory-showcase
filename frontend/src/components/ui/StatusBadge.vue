<script setup lang="ts">
/**
 * Status pill for event, booking and ticket states (issue #271, req 1.2/1.3 of #260). The text
 * comes from the fixed #263 copy - `formatBookingStatus` holds the only label that is not plain
 * sentence case ("Awaiting payment") and every other known status falls through that formatter's
 * sentence-case fallback to exactly the event/ticket wording - so this badge never invents labels
 * and a status the client has never seen reads as words instead of leaking the raw enum.
 *
 * Colour always has a matching word: the tone is derived from the status but can be overridden,
 * and unknown states render neutral rather than pretending to be good or bad.
 */
import { computed } from 'vue'

import { formatBookingStatus } from '../../utils/format'

type StatusTone = 'neutral' | 'accent' | 'success' | 'danger'

const TONE_BY_STATUS: Record<string, StatusTone> = {
  PUBLISHED: 'success',
  CONFIRMED: 'success',
  VALID: 'success',
  PENDING_PAYMENT: 'accent',
  CANCELLED: 'danger',
  EXPIRED: 'danger',
  VOID: 'danger',
}

const props = withDefaults(
  defineProps<{
    status?: string | null
    label?: string
    tone?: StatusTone
  }>(),
  { status: null, label: undefined, tone: undefined },
)

const text = computed(() => {
  const custom = props.label?.trim()
  if (custom !== undefined && custom !== '') {
    return custom
  }
  return formatBookingStatus(props.status)
})

const shownTone = computed<StatusTone>(() => {
  if (props.tone !== undefined) {
    return props.tone
  }
  const status = typeof props.status === 'string' ? props.status.trim() : ''
  return TONE_BY_STATUS[status] ?? 'neutral'
})
</script>

<template>
  <span class="status-badge" :class="`status-badge--${shownTone}`" :data-tone="shownTone">
    {{ text }}
  </span>
</template>

<style scoped>
.status-badge {
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-full);
  color: var(--color-text-muted);
  display: inline-block;
  font-size: 0.8125rem;
  line-height: 1.4;
  padding: var(--space-3xs) var(--space-xs);
  white-space: nowrap;
}

.status-badge--accent {
  border-color: var(--color-accent);
  color: var(--color-accent);
}

.status-badge--success {
  border-color: var(--color-success);
  color: var(--color-success);
}

.status-badge--danger {
  border-color: var(--color-danger);
  color: var(--color-danger);
}
</style>
