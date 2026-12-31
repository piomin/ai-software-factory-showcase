<script setup lang="ts">
/**
 * The generated event poster (issue #280, req 3.1-3.4 of #260). Nothing is uploaded or downloaded:
 * `posterDesign` hashes the event id and name and draws the result as inline SVG, so an event keeps
 * its poster across browsers and a list of events shows visibly different artwork next to each
 * other - the variant, the colour set *and* the seeded geometry all change with the id.
 *
 * Three sizes share one composition (`hero`, `card`, `thumbnail`); only `hero` and `card` write the
 * name into the art, and they do it from a fixed character budget, so a 200-character name is
 * truncated inside the box rather than reflowing the layout (N8).
 *
 * The whole poster is decoration: `aria-hidden` on the wrapper, and the readable event name is
 * always real text rendered by the consumer.
 */
import { computed } from 'vue'

import { posterDesign, posterSize, type PosterSize } from './posterDesign'

const props = withDefaults(
  defineProps<{
    eventId: string
    name?: string
    size?: PosterSize
  }>(),
  { name: '', size: 'card' },
)

const shownSize = computed<PosterSize>(() => posterSize(props.size))
const design = computed(() => posterDesign(props.eventId, props.name, shownSize.value))

const width = computed(() => design.value.geometry.width)
const height = computed(() => design.value.geometry.height)
const lineHeight = computed(() => design.value.geometry.lineHeight)
const textSize = computed(() => design.value.geometry.textSize)
const hasName = computed(() => design.value.nameLines.length > 0)

/** Opaque band under the name so the text stays readable whatever the composition drew. */
const scrim = computed(() => {
  if (!hasName.value) {
    return null
  }
  const top = design.value.firstBaseline - textSize.value
  return { top, height: design.value.geometry.height - top }
})
</script>

<template>
  <div
    class="event-poster"
    :class="`event-poster--${shownSize}`"
    data-testid="event-poster"
    :data-size="shownSize"
    :data-variant="design.variant"
    :data-palette="design.palette.name"
    aria-hidden="true"
  >
    <svg
      class="event-poster-art"
      :viewBox="design.viewBox"
      :width="width"
      :height="height"
      role="presentation"
      focusable="false"
    >
      <rect :width="width" :height="height" :fill="design.palette.background" />
      <path
        v-for="(shape, index) in design.shapes"
        :key="`shape-${index}`"
        :d="shape.d"
        :fill="shape.fill"
        :stroke="shape.stroke"
        :stroke-width="shape.strokeWidth"
        :opacity="shape.opacity"
        stroke-linecap="round"
        stroke-linejoin="round"
      />
      <rect
        v-if="scrim !== null"
        :x="0"
        :y="scrim.top"
        :width="width"
        :height="scrim.height"
        :fill="design.palette.background"
        opacity="0.78"
      />
      <text
        v-for="(line, index) in design.nameLines"
        :key="`name-${index}`"
        class="event-poster-name"
        :x="design.textX"
        :y="design.firstBaseline + index * lineHeight"
        :font-size="textSize"
        :fill="design.palette.text"
      >{{ line }}</text>
    </svg>
  </div>
</template>

<style scoped>
.event-poster {
  border-radius: var(--radius-m);
  display: block;
  overflow: hidden;
}

/* The root SVG viewport clips to the viewBox, so no generated shape can leak out of the box. */
.event-poster-art {
  display: block;
  height: auto;
  width: 100%;
}

.event-poster--thumbnail {
  width: var(--space-3xl);
}

.event-poster-name {
  font-family: var(--font-heading);
  font-weight: 700;
}
</style>
