<script setup lang="ts">
/**
 * Inline message of the kit (issue #271, req 1.2/1.3/1.4 of #260). Three variants, each carrying
 * its own icon and text so the meaning never rests on colour alone: `info` and `success` are
 * polite live regions (`role="status"`) while `danger` interrupts (`role="alert"`) - the roles
 * differ because a green confirmation must not shout over the user's typing.
 *
 * Content comes from the default slot; `dismissible` adds an icon button with an accessible name
 * that only emits `dismissed` - the parent decides whether the message disappears.
 */
import { computed } from 'vue'

import BaseIcon from './BaseIcon.vue'
import type { UiIconName } from './icons'

type AlertVariant = 'info' | 'success' | 'danger'

const ICON_BY_VARIANT: Record<AlertVariant, UiIconName> = {
  info: 'info',
  success: 'check',
  danger: 'warning',
}

const props = withDefaults(
  defineProps<{
    variant?: AlertVariant
    dismissible?: boolean
    dismissLabel?: string
  }>(),
  { variant: 'info', dismissible: false, dismissLabel: 'Dismiss message' },
)

const emit = defineEmits<{ dismissed: [] }>()

const iconName = computed<UiIconName>(() => ICON_BY_VARIANT[props.variant])
const role = computed(() => (props.variant === 'danger' ? 'alert' : 'status'))
</script>

<template>
  <div class="alert" :class="`alert--${props.variant}`" :role="role">
    <BaseIcon :name="iconName" :size="18" class="alert-icon" />
    <div class="alert-content">
      <slot />
    </div>
    <button
      v-if="dismissible"
      type="button"
      class="alert-dismiss"
      :aria-label="dismissLabel"
      @click="emit('dismissed')"
    >
      <BaseIcon name="close" :size="16" />
    </button>
  </div>
</template>

<style scoped>
.alert {
  align-items: flex-start;
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-left-width: var(--space-3xs);
  border-radius: var(--radius-s);
  color: var(--color-text);
  display: flex;
  font-size: 0.9375rem;
  gap: var(--space-xs);
  padding: var(--space-s);
}

.alert--info {
  border-left-color: var(--color-border-control);
}

.alert--info > .alert-icon {
  color: var(--color-text-muted);
}

.alert--success {
  border-left-color: var(--color-success);
}

.alert--success > .alert-icon {
  color: var(--color-success);
}

.alert--danger {
  border-left-color: var(--color-danger);
}

.alert--danger > .alert-icon {
  color: var(--color-danger);
}

.alert-content {
  flex: 1;
}

.alert-dismiss {
  background: none;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  color: var(--color-text-muted);
  cursor: pointer;
  padding: var(--space-2xs);
  transition:
    background-color var(--motion-fast) var(--easing-standard),
    color var(--motion-fast) var(--easing-standard);
}

.alert-dismiss:hover {
  background-color: var(--color-surface-raised);
  color: var(--color-text);
}

.alert-dismiss:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.alert-dismiss:active {
  background-color: var(--color-surface-raised);
}
</style>
