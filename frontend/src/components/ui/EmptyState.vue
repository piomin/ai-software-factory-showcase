<script setup lang="ts">
/**
 * Neutral "there is nothing here yet" panel (issue #271, req 1.4 of #260): icon, heading and an
 * optional description, plus a default slot for the action that would fill the list - the screen
 * decides the wording, this component only arranges it. The decorative icon is `aria-hidden`
 * because the heading already says what is empty, and an absent description renders no node.
 */
import { computed, useSlots } from 'vue'

import BaseIcon from './BaseIcon.vue'

const props = withDefaults(defineProps<{ title: string; description?: string }>(), {
  description: undefined,
})

const slots = useSlots()

const shownDescription = computed(() => {
  const text = props.description?.trim()
  return text !== undefined && text !== '' ? text : null
})
</script>

<template>
  <div class="empty-state">
    <span class="empty-state-icon" aria-hidden="true">
      <slot name="icon">
        <BaseIcon name="inbox" :size="32" />
      </slot>
    </span>
    <h3 class="empty-state-title">{{ props.title }}</h3>
    <p v-if="shownDescription !== null || slots.description !== undefined" class="empty-state-description">
      <slot name="description">{{ shownDescription }}</slot>
    </p>
    <div v-if="$slots.default" class="empty-state-action">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.empty-state {
  align-items: center;
  border: 1px dashed var(--color-border-control);
  border-radius: var(--radius-m);
  color: var(--color-text);
  display: flex;
  flex-direction: column;
  gap: var(--space-xs);
  padding: var(--space-xl) var(--space-l);
  text-align: center;
}

.empty-state-icon {
  color: var(--color-text-muted);
}

.empty-state-title {
  color: var(--color-text);
  font-family: var(--font-heading);
  font-size: 1.125rem;
  margin: 0;
}

.empty-state-description {
  color: var(--color-text-muted);
  margin: 0;
  max-width: 36ch;
}

.empty-state-action {
  margin-top: var(--space-s);
}
</style>
