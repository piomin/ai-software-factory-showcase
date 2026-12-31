<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'

import { ApiError, register } from '../api/auth'
import { redirectQuery } from '../utils/redirect'

/**
 * Sign-up form (req 1.1-1.4). The checks below run before any request, so an invalid form never
 * reaches the account service; the server still decides on a duplicate e-mail (409) and on its own
 * password policy.
 */
const MIN_PASSWORD_LENGTH = 8
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
const DUPLICATE_EMAIL_MESSAGE = 'This e-mail address is already registered'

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
      <p v-if="serverMessage !== null" class="form-error" role="alert">{{ serverMessage }}</p>
      <div class="field">
        <label for="register-email">E-mail address</label>
        <input id="register-email" v-model="email" name="email" type="email" autocomplete="email" />
        <p v-if="submitted && emailError !== null" class="field-error">{{ emailError }}</p>
      </div>
      <div class="field">
        <label for="register-display-name">Display name</label>
        <input
          id="register-display-name"
          v-model="displayName"
          name="displayName"
          type="text"
          autocomplete="name"
        />
        <p v-if="submitted && displayNameError !== null" class="field-error">{{ displayNameError }}</p>
      </div>
      <div class="field">
        <label for="register-password">Password</label>
        <input
          id="register-password"
          v-model="password"
          name="password"
          type="password"
          autocomplete="new-password"
        />
        <p v-if="submitted && passwordError !== null" class="field-error">{{ passwordError }}</p>
      </div>
      <div class="field">
        <label for="register-confirm-password">Confirm password</label>
        <input
          id="register-confirm-password"
          v-model="confirmPassword"
          name="confirmPassword"
          type="password"
          autocomplete="new-password"
        />
        <p v-if="submitted && confirmPasswordError !== null" class="field-error">
          {{ confirmPasswordError }}
        </p>
      </div>
      <button type="submit" :disabled="pending">Create account</button>
    </form>
  </section>
</template>

<style scoped>
.register-form {
  max-width: 24rem;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  margin-bottom: 0.75rem;
}

.field-error,
.form-error {
  color: #b00020;
}

.confirmation .login-link {
  display: inline-block;
  margin-top: 0.5rem;
}
</style>
