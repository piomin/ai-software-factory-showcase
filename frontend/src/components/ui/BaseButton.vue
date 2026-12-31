<script setup lang="ts">
/**
 * The kit's only button (issue #271, req 1.2/1.3 of #260). Four variants cover the app's actions:
 * `primary` for the one main action per screen, `secondary` for companions, `danger` for
 * destructive ones and `quiet` for low-emphasis controls. Every state a user can reach has a
 * style: default, hover, focus-visible, active, disabled and pending.
 *
 * `pending` is a *pending action* (request in flight): the button stays visibly enabled-looking
 * but shows a spinner, is set `disabled`, marks itself `aria-busy` and swallows clicks, so a slow
 * backend is never answered with a double submit. A declared `click` emit means the component -
 * not just the browser - blocks the event while pending or disabled.
 */
import { computed } from 'vue'

import BaseIcon from './BaseIcon.vue'

type ButtonVariant = 'primary' | 'secondary' | 'danger' | 'quiet'
type ButtonType = 'button' | 'submit' | 'reset'

const props = withDefaults(
  defineProps<{
    variant?: ButtonVariant
    disabled?: boolean
    pending?: boolean
    type?: ButtonType
  }>(),
  { variant: 'primary', disabled: false, pending: false, type: 'button' },
)

const emit = defineEmits<{ click: [event: MouseEvent] }>()

const blocked = computed(() => props.disabled || props.pending)

function onClick(event: MouseEvent): void {
  if (blocked.value) {
    event.preventDefault()
    return
  }
  emit('click', event)
}
</script>

<template>
  <button
    class="base-button"
    :class="[`base-button--${variant}`, { 'is-pending': pending }]"
    :type="type"
    :disabled="blocked"
    :aria-busy="pending ? 'true' : undefined"
    @click="onClick"
  >
    <BaseIcon v-if="pending" name="spinner" :size="16" />
    <slot />
  </button>
</template>

<style scoped>
.base-button {
  align-items: center;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-text);
  cursor: pointer;
  display: inline-flex;
  font-family: var(--font-body);
  font-size: 1rem;
  gap: var(--space-2xs);
  justify-content: center;
  line-height: 1.2;
  padding: var(--space-xs) var(--space-m);
  transition:
    background-color var(--motion-fast) var(--easing-standard),
    border-color var(--motion-fast) var(--easing-standard),
    color var(--motion-fast) var(--easing-standard),
    filter var(--motion-fast) var(--easing-standard);
}

.base-button:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.base-button:disabled {
  box-shadow: none;
  cursor: not-allowed;
  filter: saturate(0.35) brightness(0.65);
}

.base-button.is-pending {
  cursor: progress;
}

.base-button--primary {
  background-color: var(--color-accent);
  border-color: var(--color-accent);
  color: var(--color-background);
}

.base-button--primary:hover:not(:disabled) {
  filter: brightness(1.12);
}

.base-button--primary:active:not(:disabled) {
  filter: brightness(0.9);
}

.base-button--secondary {
  background-color: var(--color-surface-raised);
  border-color: var(--color-border-control);
  color: var(--color-text);
}

.base-button--secondary:hover:not(:disabled) {
  border-color: var(--color-accent);
  filter: brightness(1.12);
}

.base-button--secondary:active:not(:disabled) {
  filter: brightness(0.9);
}

.base-button--danger {
  background-color: var(--color-danger);
  border-color: var(--color-danger);
  color: var(--color-background);
}

.base-button--danger:hover:not(:disabled) {
  filter: brightness(1.12);
}

.base-button--danger:active:not(:disabled) {
  filter: brightness(0.9);
}

.base-button--quiet {
  box-shadow: none;
  color: var(--color-text-muted);
}

.base-button--quiet:hover:not(:disabled) {
  background-color: var(--color-surface-raised);
  color: var(--color-text);
}

.base-button--quiet:active:not(:disabled) {
  background-color: var(--color-surface);
}
</style>
