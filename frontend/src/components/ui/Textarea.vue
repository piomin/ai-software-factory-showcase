<script setup lang="ts">
/**
 * Multi-line input of the kit (issue #271, req 1.2/1.3 of #260). Same contract as {@link TextInput}:
 * `v-model`, automatic FormField id/`aria-describedby`/`aria-invalid` wiring unless the element
 * overrides it, and a `pending` state that disables typing while announcing `aria-busy`.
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
  emit('update:modelValue', (event.target as HTMLTextAreaElement).value)
}
</script>

<template>
  <textarea
    class="textarea"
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
.textarea {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-text);
  font-family: var(--font-body);
  font-size: 1rem;
  line-height: 1.5;
  padding: var(--space-xs) var(--space-s);
  resize: vertical;
  transition:
    border-color var(--motion-fast) var(--easing-standard),
    box-shadow var(--motion-fast) var(--easing-standard);
}

.textarea:hover:not(:disabled) {
  border-color: var(--color-text-muted);
}

.textarea:focus-visible {
  border-color: var(--color-accent);
  box-shadow: var(--shadow-md);
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.textarea:active:not(:disabled) {
  border-color: var(--color-accent);
}

.textarea:disabled {
  background-color: var(--color-surface);
  color: var(--color-text-muted);
  cursor: not-allowed;
}
</style>
