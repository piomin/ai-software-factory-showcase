<script setup lang="ts">
/**
 * Modal dialog of the kit (issue #271, req 1.3/N3 of #260). Teleported to `body`, it is a real
 * `role="dialog" aria-modal="true"` with a labelled heading, a focus trap (Tab and Shift+Tab
 * never leave it), Escape as the standard dismiss gesture, and an explicit close button - so the
 * dialog works with a keyboard alone.
 *
 * Focus is borrowed, not taken: when `open` flips true the currently focused element is remembered
 * and the first control inside gets focus; when the dialog closes - by Escape, the close button or
 * the backdrop - focus goes back to that opener, which is what N3 requires so the user does not
 * lose their place on the page. State is driven by the parent through `open` / `v-model:open`;
 * the dialog never hides itself.
 */
import { computed, nextTick, onBeforeUnmount, ref, watch, useId } from 'vue'

import BaseIcon from './BaseIcon.vue'

const props = withDefaults(
  defineProps<{
    open: boolean
    title: string
    closeLabel?: string
    closeOnBackdrop?: boolean
  }>(),
  // Dismissal is explicit (Escape or close button) by default: an accidental click outside must
  // never throw away a half-filled form; screens opt in with `close-on-backdrop`.
  { closeLabel: 'Close dialog', closeOnBackdrop: false },
)

const emit = defineEmits<{ close: []; 'update:open': [value: boolean] }>()

const titleId = `base-dialog-${useId()}-title`
const dialogRef = ref<HTMLElement | null>(null)
let opener: HTMLElement | null = null

const FOCUSABLE =
  'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'

const labelledBy = computed(() => titleId)

function focusables(): HTMLElement[] {
  if (dialogRef.value === null) {
    return []
  }
  return Array.from(dialogRef.value.querySelectorAll<HTMLElement>(FOCUSABLE))
}

function requestClose(): void {
  emit('update:open', false)
  emit('close')
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault()
    requestClose()
    return
  }
  if (event.key !== 'Tab') {
    return
  }
  const targets = focusables()
  if (targets.length === 0) {
    event.preventDefault()
    dialogRef.value?.focus()
    return
  }
  const first = targets[0]
  const last = targets[targets.length - 1]
  const active = document.activeElement
  if (event.shiftKey && (active === first || active === dialogRef.value)) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && active === last) {
    event.preventDefault()
    first.focus()
  }
}

function startTrap(): void {
  document.addEventListener('keydown', onKeydown, true)
}

function stopTrap(): void {
  document.removeEventListener('keydown', onKeydown, true)
}

function giveBackFocus(): void {
  if (opener !== null && document.contains(opener)) {
    opener.focus()
  }
  opener = null
}

watch(
  () => props.open,
  async (open) => {
    if (open) {
      opener = document.activeElement instanceof HTMLElement ? document.activeElement : null
      startTrap()
      await nextTick()
      const [first] = focusables()
      ;(first ?? dialogRef.value)?.focus()
    } else {
      stopTrap()
      giveBackFocus()
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  stopTrap()
  if (props.open) {
    giveBackFocus()
  }
})
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="dialog-backdrop" @click.self="closeOnBackdrop && requestClose()">
      <section
        ref="dialogRef"
        class="dialog-panel"
        role="dialog"
        aria-modal="true"
        :aria-labelledby="labelledBy"
        tabindex="-1"
      >
        <header class="dialog-header">
          <h2 :id="titleId" class="dialog-title">
            <slot name="title">{{ title }}</slot>
          </h2>
          <button type="button" class="dialog-close" :aria-label="closeLabel" @click="requestClose">
            <BaseIcon name="close" :size="18" />
          </button>
        </header>
        <div class="dialog-body">
          <slot />
        </div>
        <footer v-if="$slots.footer" class="dialog-footer">
          <slot name="footer" />
        </footer>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.dialog-backdrop {
  align-items: center;
  background-color: var(--color-background);
  bottom: 0;
  display: flex;
  justify-content: center;
  left: 0;
  padding: var(--space-m);
  position: fixed;
  right: 0;
  top: 0;
  z-index: 50;
}

.dialog-panel {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-m);
  box-shadow: var(--shadow-lg);
  display: flex;
  flex-direction: column;
  gap: var(--space-m);
  max-height: calc(100vh - var(--space-2xl));
  max-width: 36rem;
  padding: var(--space-l);
  width: 100%;
}

.dialog-panel:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.dialog-header {
  align-items: flex-start;
  display: flex;
  gap: var(--space-m);
  justify-content: space-between;
}

.dialog-title {
  color: var(--color-text);
  font-family: var(--font-heading);
  font-size: 1.25rem;
  margin: 0;
}

.dialog-close {
  background: none;
  border: 1px solid transparent;
  border-radius: var(--radius-s);
  color: var(--color-text-muted);
  cursor: pointer;
  padding: var(--space-2xs);
  transition:
    background-color var(--motion-fast) var(--easing-standard),
    color var(--motion-fast) var(--easing-standard);
}

.dialog-close:hover {
  background-color: var(--color-surface);
  color: var(--color-text);
}

.dialog-close:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.dialog-close:active {
  background-color: var(--color-surface);
}

.dialog-footer {
  display: flex;
  gap: var(--space-xs);
  justify-content: flex-end;
}
</style>
