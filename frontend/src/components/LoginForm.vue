<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { ApiError } from '../api/auth'
import { useAuth } from '../composables/useAuth'
import { redirectQuery, safeRedirect } from '../utils/redirect'

/**
 * Sign-in form (req 6.1). A 4xx is reported with the Problem Details `detail` from the account
 * service - wrong password and a locked account share the same generic text (2.3) - and an
 * unreachable service only ever shows the availability message (N4), so nothing here blocks the
 * rest of the app.
 */
const UNAVAILABLE_MESSAGE = 'Login is temporarily unavailable, please try again later'

const { login } = useAuth()
const route = useRoute()
const router = useRouter()

const email = ref('')
const password = ref('')
const errorMessage = ref<string | null>(null)
const pending = ref(false)

/** Same-origin absolute paths only, mirroring the router guard so `?redirect=` cannot leave the app. */
function redirectTarget(): string {
  return safeRedirect(route.query.redirect) ?? '/'
}

/** Register link that forwards the (validated) redirect so a new customer keeps their target. */
const registerTo = computed(() => ({ path: '/register', query: redirectQuery(route.query.redirect) }))

function failureMessage(reason: unknown): string {
  if (reason instanceof ApiError && reason.status >= 400 && reason.status < 500) {
    return reason.detail
  }
  return UNAVAILABLE_MESSAGE
}

async function onSubmit(): Promise<void> {
  errorMessage.value = null
  pending.value = true
  try {
    await login(email.value.trim(), password.value)
    await router.replace(redirectTarget())
  } catch (reason: unknown) {
    errorMessage.value = failureMessage(reason)
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <form class="login-form" novalidate @submit.prevent="onSubmit">
    <h2>Log in</h2>
    <p v-if="errorMessage !== null" class="form-error" role="alert">{{ errorMessage }}</p>
    <div class="field">
      <label for="login-email">E-mail address</label>
      <input id="login-email" v-model="email" name="email" type="email" autocomplete="email" />
    </div>
    <div class="field">
      <label for="login-password">Password</label>
      <input id="login-password" v-model="password" name="password" type="password" autocomplete="current-password" />
    </div>
    <button type="submit" :disabled="pending">Log in</button>
    <p class="hint">No account yet? <RouterLink class="register-link" :to="registerTo">Register</RouterLink></p>
  </form>
</template>

<style scoped>
.login-form {
  max-width: 24rem;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  margin-bottom: 0.75rem;
}

.form-error {
  color: #b00020;
}

.hint {
  margin-top: 1rem;
}
</style>
