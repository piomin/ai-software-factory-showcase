<script setup lang="ts">
import { onMounted, ref } from 'vue'

import { ApiError, changePassword, updateDisplayName } from '../api/auth'
import { useAuth } from '../composables/useAuth'

/**
 * Account screen (req 5.1-5.3): shows the e-mail and display name of the signed-in customer and
 * offers two independent forms - one for the display name, one for the password. Validation that
 * the customer can fix locally runs before any request; everything else is rendered from the
 * Problem Details returned by the account service.
 */

const MIN_PASSWORD_LENGTH = 8
const MAX_DISPLAY_NAME_LENGTH = 80

const { profile, loadProfile, setProfile } = useAuth()

const loading = ref(false)
const loadError = ref<string | null>(null)

const displayName = ref('')
const nameError = ref<string | null>(null)
const nameSaved = ref<string | null>(null)
const savingName = ref(false)

const currentPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const passwordError = ref<string | null>(null)
const passwordSaved = ref<string | null>(null)
const savingPassword = ref(false)

onMounted(async () => {
  loading.value = true
  try {
    const loaded = await loadProfile()
    displayName.value = loaded?.displayName ?? ''
  } catch (reason: unknown) {
    loadError.value = messageOf(reason)
  } finally {
    loading.value = false
  }
})

async function submitDisplayName(): Promise<void> {
  nameError.value = null
  nameSaved.value = null
  const candidate = displayName.value.trim()
  if (candidate === '') {
    nameError.value = 'Display name is required'
    return
  }
  if (candidate.length > MAX_DISPLAY_NAME_LENGTH) {
    nameError.value = `Display name must be at most ${MAX_DISPLAY_NAME_LENGTH} characters`
    return
  }
  savingName.value = true
  try {
    const updated = await updateDisplayName(candidate)
    setProfile(updated)
    displayName.value = updated.displayName
    nameSaved.value = 'Display name updated'
  } catch (reason: unknown) {
    nameError.value = messageOf(reason)
  } finally {
    savingName.value = false
  }
}

async function submitPassword(): Promise<void> {
  passwordError.value = null
  passwordSaved.value = null
  if (newPassword.value.length < MIN_PASSWORD_LENGTH) {
    passwordError.value = `New password must be at least ${MIN_PASSWORD_LENGTH} characters`
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    passwordError.value = 'Passwords do not match'
    return
  }
  savingPassword.value = true
  try {
    await changePassword(currentPassword.value, newPassword.value)
    currentPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
    passwordSaved.value = 'Password updated'
  } catch (reason: unknown) {
    passwordError.value = messageOf(reason)
  } finally {
    savingPassword.value = false
  }
}

function messageOf(reason: unknown): string {
  return reason instanceof ApiError || reason instanceof Error ? reason.message : 'Something went wrong'
}
</script>

<template>
  <section class="profile">
    <h2>Profile</h2>

    <p v-if="loading" class="loading">Loading profile...</p>
    <p v-else-if="loadError" class="error load-error">{{ loadError }}</p>
    <dl v-else-if="profile" class="account-details">
      <dt>E-mail</dt>
      <dd class="email">{{ profile.email }}</dd>
      <dt>Display name</dt>
      <dd class="display-name">{{ profile.displayName }}</dd>
    </dl>

    <form class="display-name-form" @submit.prevent="submitDisplayName">
      <h3>Change display name</h3>
      <label for="displayName">Display name</label>
      <input id="displayName" v-model="displayName" name="displayName" type="text" :maxlength="MAX_DISPLAY_NAME_LENGTH" />
      <p v-if="nameError" class="error name-error">{{ nameError }}</p>
      <p v-if="nameSaved" class="success name-saved">{{ nameSaved }}</p>
      <button type="submit" class="save-name" :disabled="savingName">Save display name</button>
    </form>

    <form class="password-form" @submit.prevent="submitPassword">
      <h3>Change password</h3>
      <label for="currentPassword">Current password</label>
      <input id="currentPassword" v-model="currentPassword" name="currentPassword" type="password" autocomplete="current-password" />
      <label for="newPassword">New password</label>
      <input id="newPassword" v-model="newPassword" name="newPassword" type="password" autocomplete="new-password" />
      <label for="confirmPassword">Confirm new password</label>
      <input id="confirmPassword" v-model="confirmPassword" name="confirmPassword" type="password" autocomplete="new-password" />
      <p v-if="passwordError" class="error password-error">{{ passwordError }}</p>
      <p v-if="passwordSaved" class="success password-saved">{{ passwordSaved }}</p>
      <button type="submit" class="save-password" :disabled="savingPassword">Change password</button>
    </form>
  </section>
</template>

<style scoped>
.profile {
  max-width: 480px;
  margin: 0 auto;
}

.account-details {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.25rem 1rem;
  margin-bottom: 1.5rem;
}

.account-details dt {
  font-weight: 600;
}

.account-details dd {
  margin: 0;
}

form {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
  padding: 1rem;
  border: 1px solid #ddd;
  border-radius: 4px;
  margin-bottom: 1.5rem;
}

.error {
  color: #b00020;
}

.success {
  color: #1b7f3a;
}
</style>
