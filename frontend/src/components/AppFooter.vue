<script setup lang="ts">
/**
 * App shell footer (req 2.2 of #260): deliberately small - the wordmark, one line about what the
 * app is, and a way back to the events. It sits at the bottom of the shell's column layout, so it
 * only appears below the fold when a screen actually fills the viewport.
 */
</script>

<template>
  <footer class="app-footer">
    <div class="app-footer-inner">
      <p class="footer-brand">Ticket Booking</p>
      <p class="footer-note">A ticket booking showcase built with Spring Boot microservices and Vue 3.</p>
      <RouterLink class="footer-link" to="/">Browse events</RouterLink>
    </div>
  </footer>
</template>

<style scoped>
.app-footer {
  border-top: 1px solid var(--color-border-control);
  background-color: var(--color-surface);
  margin-top: var(--space-2xl);
}

.app-footer-inner {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-2xs) var(--space-m);
  margin-inline: auto;
  max-width: 76rem;
  padding: var(--space-m) var(--space-m) var(--space-l);
  width: 100%;
}

.footer-brand {
  color: var(--color-text);
  font-family: var(--font-heading);
  font-size: 1rem;
  font-weight: 700;
  margin: 0;
}

.footer-note {
  color: var(--color-text-muted);
  margin: 0;
}

.footer-link {
  color: var(--color-accent);
  margin-inline-start: auto;
}
</style>
