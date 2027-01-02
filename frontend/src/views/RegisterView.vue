<script setup lang="ts">
/**
 * Registration screen (req 9 of #260). Same artwork split as the log-in screen - form beside a
 * generated event poster on desktop, form first on a phone - and the artwork column fails to a static
 * poster on its own, so a broken event-service never blocks creating an account.
 */
import AuthArtwork from '../components/AuthArtwork.vue'
import RegisterForm from '../components/RegisterForm.vue'
</script>

<template>
  <div class="auth-split">
    <div class="auth-form">
      <RegisterForm />
    </div>
    <div class="auth-art">
      <AuthArtwork />
    </div>
  </div>
</template>

<style scoped>
.auth-split {
  display: grid;
  gap: var(--space-xl);
  grid-template-columns: 1fr;
  width: 100%;
}

.auth-form {
  display: flex;
  justify-content: center;
}

.auth-art {
  display: flex;
  justify-content: center;
}

@media (min-width: 56.25rem) {
  .auth-split {
    align-items: center;
    column-gap: calc(var(--space-xl) * 2);
    grid-template-columns: minmax(0, 28rem) minmax(0, 1fr);
  }

  .auth-form {
    justify-content: flex-start;
  }
}
</style>
