<script setup lang="ts">
/**
 * Renders one icon from the kit's inline-SVG set (issue #271, req 1.4 of #260). Decorative by
 * default (`aria-hidden`); pass `title` to make it meaningful (`role="img"` + `<title>`), e.g. an
 * icon-only control should instead put an `aria-label` on the control and keep the icon untitled.
 * The `spinner` icon turns on its own; the animation respects `prefers-reduced-motion`.
 */
import { computed, useId } from 'vue'

import { ICON_PATHS, type UiIconName } from './icons'

const props = withDefaults(
  defineProps<{
    name: UiIconName
    size?: number
    title?: string
  }>(),
  { size: 24, title: undefined },
)

const paths = computed<readonly string[]>(() => ICON_PATHS[props.name] ?? [])
const titleId = `base-icon-${useId()}`
</script>

<template>
  <svg
    class="base-icon"
    :class="{ 'base-icon--spin': name === 'spinner' }"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="1.7"
    stroke-linecap="round"
    stroke-linejoin="round"
    focusable="false"
    :role="title !== undefined ? 'img' : undefined"
    :aria-hidden="title !== undefined ? undefined : 'true'"
    :aria-labelledby="title !== undefined ? titleId : undefined"
  >
    <title v-if="title !== undefined" :id="titleId">{{ title }}</title>
    <path v-for="(d, index) in paths" :key="index" :d="d" />
  </svg>
</template>

<style scoped>
.base-icon {
  display: inline-block;
  flex: none;
  vertical-align: middle;
}

.base-icon--spin {
  /* One turn per --motion-payment-success (the longest token): slow enough to watch without
     flashing, and no literal duration may join the kit. */
  animation: base-icon-spin var(--motion-payment-success) linear infinite;
  transform-origin: center;
}

@keyframes base-icon-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .base-icon--spin {
    animation: none;
  }
}
</style>
