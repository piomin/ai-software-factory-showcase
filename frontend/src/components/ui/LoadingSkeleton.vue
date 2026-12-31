<script setup lang="ts">
/**
 * Placeholder shown while content loads (issue #271, req 1.4 of #260). The root is the polite
 * live region: assistive tech reads the visually hidden label ("Loading", by default) once and
 * the bars themselves stay `aria-hidden`, so a skeleton never masquerades as content.
 *
 * The pulse animates opacity only, and `prefers-reduced-motion: reduce` stops it. `lines` is
 * clamped to at least one so a mis-set prop can never produce an invisible loading state.
 */
import { computed } from 'vue'

const props = withDefaults(defineProps<{ lines?: number; label?: string }>(), {
  lines: 3,
  label: 'Loading',
})

const lineCount = computed(() => {
  const requested = Number.isFinite(props.lines) ? Math.floor(props.lines) : 1
  return Math.max(1, requested)
})
</script>

<template>
  <div class="loading-skeleton" role="status" aria-busy="true">
    <span class="loading-skeleton-label visually-hidden">{{ props.label }}</span>
    <span
      v-for="line in lineCount"
      :key="line"
      class="loading-skeleton-line"
      :class="`loading-skeleton-line--${(line % 3) + 1}`"
      aria-hidden="true"
    ></span>
  </div>
</template>

<style scoped>
.loading-skeleton {
  display: flex;
  flex-direction: column;
  gap: var(--space-xs);
}

.visually-hidden {
  border: 0;
  clip-path: inset(50%);
  height: 1px;
  margin: 0;
  overflow: hidden;
  padding: 0;
  position: fixed;
  white-space: nowrap;
  width: 1px;
}

.loading-skeleton-line {
  animation: loading-skeleton-pulse var(--motion-payment-success) var(--easing-standard) infinite;
  background-color: var(--color-surface-raised);
  border-radius: var(--radius-xs);
  height: var(--space-m);
}

.loading-skeleton-line--1 {
  width: 100%;
}

.loading-skeleton-line--2 {
  width: 75%;
}

.loading-skeleton-line--3 {
  width: 50%;
}

@keyframes loading-skeleton-pulse {
  50% {
    opacity: 0.45;
  }
}

@media (prefers-reduced-motion: reduce) {
  .loading-skeleton-line {
    animation: none;
  }
}
</style>
