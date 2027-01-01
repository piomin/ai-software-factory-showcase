<script setup lang="ts">
/**
 * Shared load-failure state of the kit (issue #324, req 8.1/8.3 of #261): a screen that could not
 * load its data does not end in a dead-end message - the danger `Alert` names what went wrong and
 * the `Try again` button underneath repeats the very same load, so the retry target is the parent's
 * fetch function and can never drift away from it.
 *
 * `retryable` is false for an answer that cannot change when the call is repeated - a 404 the screen
 * renders as "not found", a 409 the customer has to act on, a 403 that says they are not the
 * audience - and those keep the plain message without a button. Only a 5xx or a network failure is
 * worth repeating, which is why the flag exists instead of a button on every error.
 *
 * Rendering nothing for an absent message keeps the component usable straight in a `v-if` chain:
 * `LoadError :message="loadError"` shows the alert plus the button, and `null` shows neither.
 */
import Alert from './Alert.vue'
import BaseButton from './BaseButton.vue'

withDefaults(
  defineProps<{
    message: string | null
    /** Whether repeating the call could change the answer; false renders the message alone. */
    retryable?: boolean
  }>(),
  { retryable: true },
)

const emit = defineEmits<{ retry: [] }>()
</script>

<template>
  <div v-if="message !== null && message !== ''" class="load-error">
    <Alert variant="danger" class="load-error-message">{{ message }}</Alert>
    <BaseButton v-if="retryable" class="retry-button" variant="secondary" @click="emit('retry')">
      Try again
    </BaseButton>
  </div>
</template>

<style scoped>
.load-error {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
}

.retry-button {
  align-self: flex-start;
}
</style>
