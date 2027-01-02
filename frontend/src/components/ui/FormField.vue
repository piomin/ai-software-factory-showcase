<script setup lang="ts">
/**
 * Label, hint and error wiring around any form control (issue #271, req 1.2/1.3 of #260). The
 * field owns one id shared with the control through {@link FORM_FIELD_KEY}: the `<label for>`
 * matches the control, and `aria-describedby` lists the hint and the error only while they exist,
 * so a screen reader never reads a removed message and an absent hint renders no node at all.
 * The error is announced (`role="alert"`) and shown in the danger token colour - never as colour
 * alone, because it carries its own text.
 *
 * A hint made only of whitespace counts as absent; a blank `error` clears the invalid state, which
 * is what lets a parent keep one `error` prop for "no problem" as `null` does.
 */
import { computed, provide, useId } from 'vue'

import { FORM_FIELD_KEY } from './formFieldContext'

const props = withDefaults(
  defineProps<{
    label: string
    hint?: string
    error?: string | null
    id?: string
    required?: boolean
  }>(),
  { hint: undefined, error: null, id: undefined, required: false },
)

function filled(value: string | null | undefined): string | null {
  const trimmed = typeof value === 'string' ? value.trim() : ''
  return trimmed === '' ? null : trimmed
}

// useId needs the setup instance, so it runs once here, not lazily inside the computed.
const generatedId = `field-${useId()}`
const inputId = computed(() => props.id ?? generatedId)
const hint = computed(() => filled(props.hint))
const error = computed(() => filled(props.error))
const hintId = computed(() => `${inputId.value}-hint`)
const errorId = computed(() => `${inputId.value}-error`)

const describedBy = computed(() => {
  const ids = [hint.value !== null ? hintId.value : null, error.value !== null ? errorId.value : null]
  const joined = ids.filter((id): id is string => id !== null).join(' ')
  return joined === '' ? null : joined
})

provide(FORM_FIELD_KEY, {
  inputId,
  describedBy,
  invalid: computed(() => error.value !== null),
  required: computed(() => props.required),
})
</script>

<template>
  <div class="form-field">
    <label class="field-label" :for="inputId">
      {{ label }}
      <span v-if="required" class="field-required">*</span>
    </label>
    <slot />
    <p v-if="hint !== null" :id="hintId" class="field-hint">{{ hint }}</p>
    <p v-if="error !== null" :id="errorId" class="field-error" role="alert">{{ error }}</p>
  </div>
</template>

<style scoped>
.form-field {
  display: flex;
  flex-direction: column;
  gap: var(--space-2xs);
}

.field-label {
  color: var(--color-text);
  font-family: var(--font-heading);
  font-weight: 600;
}

.field-required {
  color: var(--color-accent);
}

.field-hint {
  color: var(--color-text-muted);
  font-size: 0.875rem;
  margin: 0;
}

.field-error {
  color: var(--color-danger);
  font-size: 0.875rem;
  margin: 0;
}
</style>
