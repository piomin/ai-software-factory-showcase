<script setup lang="ts">
/**
 * Password input of the kit (issue #301, req 9.3 of #260). Same `v-model` and `FormField` wiring as
 * {@link TextInput} - inside a {@link FormField} it takes the field's `id` and `aria-describedby`/
 * `aria-invalid` through the injected context - and adds a show/hide toggle so a password field is
 * never a blind box.
 *
 * The toggle is a real button carrying its own accessible name (`aria-label`) and an `aria-pressed`
 * state, so screen readers announce "Show password, toggle button, off/on" and the icon stays
 * decorative. Revealing the value only flips the native `type` between `password` and `text`; the
 * value itself is never logged or changed. While `pending`/`disabled` both the input and the toggle
 * are inert, mirroring the kit's disabled semantics.
 */
import { computed, inject, ref } from 'vue'

import BaseIcon from './BaseIcon.vue'
import { FORM_FIELD_KEY } from './formFieldContext'

const props = withDefaults(
  defineProps<{
    modelValue?: string
    name?: string
    pending?: boolean
    disabled?: boolean
    autocomplete?: string
  }>(),
  { modelValue: '', name: undefined, pending: false, disabled: false, autocomplete: undefined },
)

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const field = inject(FORM_FIELD_KEY, null)
const visible = ref(false)

const blocked = computed(() => props.disabled || props.pending)
const inputType = computed(() => (visible.value ? 'text' : 'password'))
const toggleLabel = computed(() => (visible.value ? 'Hide password' : 'Show password'))

function onInput(event: Event): void {
  emit('update:modelValue', (event.target as HTMLInputElement).value)
}

function toggle(): void {
  visible.value = !visible.value
}
</script>

<template>
  <span class="password-input">
    <input
      class="password-input__field"
      :type="inputType"
      :value="modelValue"
      :name="name"
      :autocomplete="autocomplete"
      :disabled="blocked"
      :aria-busy="pending ? 'true' : undefined"
      :aria-invalid="field?.invalid.value ? 'true' : undefined"
      :aria-describedby="field?.describedBy.value ?? undefined"
      :id="field?.inputId.value"
      :required="field?.required.value ? true : undefined"
      @input="onInput"
    />
    <button
      class="password-input__toggle"
      type="button"
      :aria-label="toggleLabel"
      :aria-pressed="visible ? 'true' : 'false'"
      :disabled="blocked"
      data-testid="password-toggle"
      @click="toggle"
    >
      <BaseIcon :name="visible ? 'eye-off' : 'eye'" :size="18" />
    </button>
  </span>
</template>

<style scoped>
.password-input {
  display: flex;
  position: relative;
}

.password-input__field {
  background-color: var(--color-surface-raised);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  color: var(--color-text);
  flex: 1;
  font-family: var(--font-body);
  font-size: 1rem;
  line-height: 1.5;
  padding: var(--space-xs) var(--space-xl) var(--space-xs) var(--space-s);
  transition:
    border-color var(--motion-fast) var(--easing-standard),
    box-shadow var(--motion-fast) var(--easing-standard);
}

.password-input__field:hover:not(:disabled) {
  border-color: var(--color-text-muted);
}

.password-input__field:focus-visible {
  border-color: var(--color-accent);
  box-shadow: var(--shadow-md);
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.password-input__field:disabled {
  background-color: var(--color-surface);
  color: var(--color-text-muted);
  cursor: not-allowed;
}

.password-input__toggle {
  align-items: center;
  background: none;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  color: var(--color-text-muted);
  cursor: pointer;
  display: inline-flex;
  justify-content: center;
  padding: var(--space-2xs);
  position: absolute;
  right: var(--space-xs);
  top: 50%;
  transform: translateY(-50%);
  transition:
    color var(--motion-fast) var(--easing-standard),
    background-color var(--motion-fast) var(--easing-standard);
}

.password-input__toggle:hover:not(:disabled) {
  background-color: var(--color-surface);
  color: var(--color-text);
}

.password-input__toggle:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.password-input__toggle:disabled {
  color: var(--color-text-muted);
  cursor: not-allowed;
}
</style>
