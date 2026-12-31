<script setup lang="ts">
/**
 * Single-line text input for the kit (issue #271, req 1.2/1.3 of #260). `v-model` compatible, and
 * inside a {@link FormField} it picks up the field's id plus `aria-describedby`/`aria-invalid`
 * itself; an explicit `id` or `aria-describedby` on the element always wins, so a screen can still
 * wire things up by hand.
 *
 * `pending` marks a request that consumes the value: the input is disabled, announces `aria-busy`
 * and cannot be typed into, while the field keeps showing its current content. Disabled styling is
 * a deliberate lower-contrast state paired with `not-allowed` - not-allowed - cursor, and the
 * value stays readable through the token colours.
 */
import { computed, inject } from 'vue'

import { FORM_FIELD_KEY } from './formFieldContext'

const props = withDefaults(
  defineProps<{
    modelValue?: string
    pending?: boolean
    disabled?: boolean
  }>(),
  { modelValue: '', pending: false, disabled: false },
)

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const field = inject(FORM_FIELD_KEY, null)

const blocked = computed(() => props.disabled || props.pending)

function onInput(event: Event): void {
  emit('update:modelValue', (event.target as HTMLInputElement).value)
}
</script>

<template>
  <input
    class="text-input"
    type="text"
    :value="modelValue"
    :disabled="blocked"
    :aria-busy="pending ? 'true' : undefined"
    :aria-invalid="field?.invalid.value ? 'true' : undefined"
    :aria-describedby="field?.describedBy.value ?? undefined"
    :id="field?.inputId.value"
    :required="field?.required.value ? true : undefined"
    @input="onInput"
  />
</template>

<style scoped>
.text-input {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-text);
  font-family: var(--font-body);
  font-size: 1rem;
  line-height: 1.5;
  padding: var(--space-xs) var(--space-s);
  transition:
    border-color var(--motion-fast) var(--easing-standard),
    box-shadow var(--motion-fast) var(--easing-standard);
}

.text-input:hover:not(:disabled) {
  border-color: var(--color-text-muted);
}

.text-input:focus-visible {
  border-color: var(--color-accent);
  box-shadow: var(--shadow-md);
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.text-input:active:not(:disabled) {
  border-color: var(--color-accent);
}

.text-input:disabled {
  background-color: var(--color-surface);
  color: var(--color-text-muted);
  cursor: not-allowed;
}
</style>
