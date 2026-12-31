<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'

import { ApiError, register } from '../api/auth'
import { redirectQuery } from '../utils/redirect'
import Alert from './ui/Alert.vue'
import BaseButton from './ui/BaseButton.vue'
import FormField from './ui/FormField.vue'
import PasswordInput from './ui/PasswordInput.vue'
import TextInput from './ui/TextInput.vue'

/**
 * Sign-up form (req 1.1-1.4, redesigned by 9.3 of #260). The checks below run before any request, so
 * an invalid form never reaches the account service; the server still decides on a duplicate e-mail
 * (409) and on its own password policy.
 *
 * The password rules are shown as a hint next to the field *before* any submit, so the customer
 * knows them up front; the matching error still only appears once they have tried to submit, keeping
 * the validate-on-submit behaviour. Both password fields expose a show/hide toggle.
 */
const MIN_PASSWORD_LENGTH = 8
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
const DUPLICATE_EMAIL_MESSAGE = 'This e-mail address is already registered'
const PASSWORD_RULES_HINT = `Use at least ${MIN_PASSWORD_LENGTH} characters.`

const route = useRoute()

/** Login link that forwards the (validated) redirect so the customer returns to their target. */
const loginTo = computed(() => ({ path: '/login', query: redirectQuery(route.query.redirect) }))

const email = ref('')
const displayName = ref('')
const password = ref('')
const confirmPassword = ref('')
const submitted = ref(false)
const pending = ref(false)
const serverMessage = ref<string | null>(null)
const registered = ref(false)

const emailError = computed(() =>
  EMAIL_PATTERN.test(email.value.trim()) ? null : 'Please enter a valid e-mail address',
)
const displayNameError = computed(() =>
  displayName.value.trim() === '' ? 'Please enter your display name' : null,
)
const passwordError = computed(() =>
  password.value.length < MIN_PASSWORD_LENGTH
    ? `Password must be at least ${MIN_PASSWORD_LENGTH} characters`
    : null,
)
const confirmPasswordError = computed(() =>
  confirmPassword.value !== password.value ? 'Passwords do not match' : null,
)
const invalid = computed(
  () =>
    emailError.value !== null ||
    displayNameError.value !== null ||
    passwordError.value !== null ||
    confirmPasswordError.value !== null,
)

function failureMessage(reason: unknown): string {
  if (!(reason instanceof ApiError)) {
    return 'Registration is temporarily unavailable, please try again later'
  }
  if (reason.status === 409) {
    return DUPLICATE_EMAIL_MESSAGE
  }
  if (reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return reason.message
}

async function onSubmit(): Promise<void> {
  submitted.value = true
  serverMessage.value = null
  if (invalid.value) {
    return
  }
  pending.value = true
  try {
    await register({
      email: email.value.trim(),
      displayName: displayName.value.trim(),
      password: password.value,
    })
    registered.value = true
  } catch (reason: unknown) {
    serverMessage.value = failureMessage(reason)
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <section class="register-form">
    <h2>Register</h2>
    <div v-if="registered" class="confirmation" role="status">
      <p>Account created, you can now log in.</p>
      <RouterLink class="login-link" :to="loginTo">Log in</RouterLink>
    </div>
    <form v-else novalidate @submit.prevent="onSubmit">
      <Alert v-if="serverMessage !== null" class="form-error" variant="danger">{{ serverMessage }}</Alert>
      <FormField label="E-mail address" id="register-email" :error="submitted ? emailError : null">
        <TextInput v-model="email" name="email" type="email" autocomplete="email" />
      </FormField>
      <FormField
        label="Display name"
        id="register-display-name"
        hint="Shown to the organizer with your reservation."
        :error="submitted ? displayNameError : null"
      >
        <TextInput v-model="displayName" name="displayName" autocomplete="name" />
      </FormField>
      <FormField
        label="Password"
        id="register-password"
        :hint="PASSWORD_RULES_HINT"
        :error="submitted ? passwordError : null"
      >
        <PasswordInput v-model="password" name="password" autocomplete="new-password" />
      </FormField>
      <FormField
        label="Confirm password"
        id="register-confirm-password"
        hint="Type the same password again."
        :error="submitted ? confirmPasswordError : null"
      >
        <PasswordInput v-model="confirmPassword" name="confirmPassword" autocomplete="new-password" />
      </FormField>
      <BaseButton class="register-submit" type="submit" :pending="pending">Create account</BaseButton>
    </form>
  </section>
</template>

<style scoped>
.register-form {
  max-width: 24rem;
  width: 100%;
}

.register-form h2 {
  margin-top: 0;
}

form {
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
}

.confirmation .login-link {
  display: inline-block;
  margin-top: var(--space-xs);
}
</style>
