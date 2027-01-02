<script setup lang="ts">
/**
 * Log-in screen (req 9 of #260). On desktop the form sits beside a generated event poster; on a phone
 * it is a single column with the form first. The artwork column fetches independently and degrades to
 * a static poster, so a broken event-service never blocks signing in.
 */
import AuthArtwork from '../components/AuthArtwork.vue'
import LoginForm from '../components/LoginForm.vue'
</script>

<template>
  <div class="auth-split">
    <div class="auth-form">
      <LoginForm />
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
