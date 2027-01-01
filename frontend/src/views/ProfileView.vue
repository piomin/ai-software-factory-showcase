<script setup lang="ts">
import { onMounted, ref } from 'vue'

import { ApiError, changePassword, updateDisplayName } from '../api/auth'
import { useAuth } from '../composables/useAuth'
import Alert from '../components/ui/Alert.vue'
import BaseButton from '../components/ui/BaseButton.vue'
import FormField from '../components/ui/FormField.vue'
import PasswordInput from '../components/ui/PasswordInput.vue'
import TextInput from '../components/ui/TextInput.vue'

/**
 * Account screen (req 5.1-5.3, redesigned by 9.3/9.4 of #260). Grouped into three labelled sections -
 * account data, change display name, change password - each carrying its own inline success/error
 * {@link Alert} beside its own form, so a message for one action never appears under another. The
 * fields use the shared kit and every password input has a show/hide toggle; the password rules are
 * shown as a hint before any submit. While a save is outstanding its button says `Saving...`, so the
 * message and the button that produced it stay one block the customer can read at a glance (#324).
 *
 * Validation the customer can fix locally still runs before a request; everything else is rendered
 * from the Problem Details returned by the account service. `useAuth` and the 401 redirect (#97/#98,
 * N1) live outside this component and are untouched.
 */

const MIN_PASSWORD_LENGTH = 8
const MAX_DISPLAY_NAME_LENGTH = 80
const DISPLAY_NAME_HINT = 'Shown to the organizer with your reservation.'
const PASSWORD_RULES_HINT = `Use at least ${MIN_PASSWORD_LENGTH} characters.`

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

    <section class="profile-section account-section" aria-labelledby="account-heading">
      <h3 id="account-heading">Account</h3>
      <p v-if="loading" class="loading">Loading profile...</p>
      <Alert v-else-if="loadError !== null" variant="danger" class="load-error">{{ loadError }}</Alert>
      <dl v-else-if="profile !== null" class="account-details">
        <dt>E-mail</dt>
        <dd class="email">{{ profile.email }}</dd>
        <dt>Display name</dt>
        <dd class="display-name">{{ profile.displayName }}</dd>
      </dl>
    </section>

    <section class="profile-section name-section" aria-labelledby="name-heading">
      <h3 id="name-heading">Change display name</h3>
      <form class="display-name-form" novalidate @submit.prevent="submitDisplayName">
        <FormField label="Display name" id="displayName" :hint="DISPLAY_NAME_HINT" :error="nameError">
          <TextInput v-model="displayName" name="displayName" :maxlength="MAX_DISPLAY_NAME_LENGTH" autocomplete="name" />
        </FormField>
        <Alert v-if="nameSaved !== null" variant="success" class="name-saved">{{ nameSaved }}</Alert>
        <BaseButton type="submit" class="save-name" :pending="savingName">
          {{ savingName ? 'Saving...' : 'Save display name' }}
        </BaseButton>
      </form>
    </section>

    <section class="profile-section password-section" aria-labelledby="password-heading">
      <h3 id="password-heading">Change password</h3>
      <form class="password-form" novalidate @submit.prevent="submitPassword">
        <FormField label="Current password" id="currentPassword">
          <PasswordInput v-model="currentPassword" name="currentPassword" autocomplete="current-password" />
        </FormField>
        <FormField label="New password" id="newPassword" :hint="PASSWORD_RULES_HINT" :error="passwordError">
          <PasswordInput v-model="newPassword" name="newPassword" autocomplete="new-password" />
        </FormField>
        <FormField label="Confirm new password" id="confirmPassword">
          <PasswordInput v-model="confirmPassword" name="confirmPassword" autocomplete="new-password" />
        </FormField>
        <Alert v-if="passwordSaved !== null" variant="success" class="password-saved">{{ passwordSaved }}</Alert>
        <BaseButton type="submit" class="save-password" :pending="savingPassword">
          {{ savingPassword ? 'Saving...' : 'Change password' }}
        </BaseButton>
      </form>
    </section>
  </section>
</template>

<style scoped>
.profile {
  display: flex;
  flex-direction: column;
  gap: var(--space-m);
  margin: 0 auto;
  max-width: 32rem;
  width: 100%;
}

.profile h2 {
  margin: 0;
}

.profile-section {
  background-color: var(--color-surface);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-s);
  box-shadow: var(--shadow-sm);
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
  padding: var(--space-m);
}

.profile-section h3 {
  margin: 0;
}

.account-details {
  display: grid;
  gap: var(--space-2xs) var(--space-m);
  grid-template-columns: auto 1fr;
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
  gap: var(--space-s);
}

.loading {
  color: var(--color-text-muted);
  margin: 0;
}
</style>
