<script setup lang="ts">
import { useRouter } from 'vue-router'
import { useAuth } from '../composables/useAuth'

const { isAuthenticated, isOrganizer, profile, logout } = useAuth()
const router = useRouter()

async function onLogout(): Promise<void> {
  await logout()
  await router.push('/')
}
</script>

<template>
  <header class="app-header">
    <RouterLink to="/" class="brand">Ticket Booking</RouterLink>
    <nav class="account">
      <template v-if="isAuthenticated">
        <RouterLink to="/my-reservations" class="my-reservations">My reservations</RouterLink>
        <RouterLink v-if="isOrganizer" to="/my-events" class="my-events">My events</RouterLink>
        <RouterLink to="/profile" class="profile">Profile</RouterLink>
        <span class="display-name">{{ profile?.displayName ?? 'Account' }}</span>
        <button type="button" class="logout" @click="onLogout">Log out</button>
      </template>
      <RouterLink v-else to="/login" class="login">Log in</RouterLink>
    </nav>
  </header>
</template>

<style scoped>
.app-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0.75rem 1rem;
  border-bottom: 1px solid #ddd;
  margin-bottom: 1.5rem;
}

.app-header .brand {
  font-weight: bold;
  text-decoration: none;
  color: inherit;
}

.account {
  display: flex;
  align-items: center;
  gap: 0.75rem;
}

.display-name {
  font-weight: 600;
}

.logout {
  cursor: pointer;
}
</style>
