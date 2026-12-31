<script setup lang="ts">
/**
 * The paper ticket motif of the redesign (issue #280, req 1.2 of #260): a `--color-paper` panel with
 * a perforated tear-off stub, used by tickets, reservations and summaries (7.x, 8.x). The body goes
 * in the default slot and the tear-off part in the `stub` slot; without a `stub` the component is a
 * plain paper panel, so no punch line appears out of nowhere.
 *
 * The tear line and the half-moon notches at its ends are painted in the app's background colour,
 * which is what makes them read as punched holes on the dark surfaces the motif is designed for;
 * they are decoration, hence `aria-hidden`. Amber stays reserved for actions and selection, so this
 * component never uses it. Printing swaps the punched look for a plain dashed line, because a dark
 * circle prints as a blob instead of a hole.
 */
import { useSlots } from 'vue'

type StubOrientation = 'vertical' | 'horizontal'

withDefaults(defineProps<{ orientation?: StubOrientation }>(), { orientation: 'vertical' })

const slots = useSlots()
</script>

<template>
  <article class="ticket-stub" :class="`ticket-stub--${orientation}`" data-testid="ticket-stub">
    <div class="ticket-stub-body" data-testid="ticket-stub-body">
      <slot />
    </div>
    <template v-if="slots.stub !== undefined">
      <span
        class="ticket-stub-perforation"
        data-testid="ticket-stub-perforation"
        aria-hidden="true"
      ></span>
      <div class="ticket-stub-coupon" data-testid="ticket-stub-coupon">
        <slot name="stub" />
      </div>
    </template>
  </article>
</template>

<style scoped>
.ticket-stub {
  background-color: var(--color-paper);
  border-radius: var(--radius-m);
  box-shadow: var(--shadow-md);
  color: var(--color-background);
  display: flex;
  position: relative;
}

.ticket-stub--vertical {
  flex-direction: column;
}

.ticket-stub--horizontal {
  flex-direction: row;
}

.ticket-stub-body {
  flex: 1 1 auto;
  padding: var(--space-l);
}

.ticket-stub-coupon {
  flex: 0 0 auto;
  padding: var(--space-l);
}

.ticket-stub-perforation {
  align-self: stretch;
  flex: 0 0 auto;
  position: relative;
}

.ticket-stub-perforation::before,
.ticket-stub-perforation::after {
  background-color: var(--color-background);
  border-radius: var(--radius-full);
  content: '';
  height: var(--space-s);
  position: absolute;
  width: var(--space-s);
}

/* Stub below the body: the tear runs across the panel with a notch at each end. */
.ticket-stub--vertical .ticket-stub-perforation {
  border-top: 2px dashed var(--color-background);
  margin: 0 var(--space-m);
}

.ticket-stub--vertical .ticket-stub-perforation::before {
  left: calc(var(--space-s) / -2);
  top: calc(var(--space-s) / -2 * -1);
}

.ticket-stub--vertical .ticket-stub-perforation::after {
  right: calc(var(--space-s) / -2);
  top: calc(var(--space-s) / -2 * -1);
}

/* Stub beside the body: the tear runs down the panel with a notch above and below. */
.ticket-stub--horizontal .ticket-stub-perforation {
  border-left: 2px dashed var(--color-background);
  margin: var(--space-m) 0;
}

.ticket-stub--horizontal .ticket-stub-perforation::before {
  left: calc(var(--space-s) / -2);
  top: calc(var(--space-s) / -2);
}

.ticket-stub--horizontal .ticket-stub-perforation::after {
  bottom: calc(var(--space-s) / -2);
  left: calc(var(--space-s) / -2);
}

@media print {
  .ticket-stub {
    box-shadow: none;
  }

  .ticket-stub-perforation {
    border-color: var(--color-border-control);
  }

  .ticket-stub-perforation::before,
  .ticket-stub-perforation::after {
    content: none;
  }
}
</style>
