<script setup lang="ts">
/**
 * 404 screen (req 2.5 of #260): the catch-all route sends every unknown path here so a mistyped or
 * stale link answers with the app's own layout instead of a blank page or a server error page. The
 * only job of this screen is to hand the visitor back to the events.
 */
import BaseIcon from '../components/ui/BaseIcon.vue'
</script>

<template>
  <section class="not-found">
    <p class="not-found-code" aria-hidden="true">404</p>
    <span class="not-found-icon" aria-hidden="true">
      <BaseIcon name="search" :size="36" />
    </span>
    <h2 class="not-found-title">Page not found</h2>
    <p class="not-found-text">
      Nothing lives at that address. The page may have been renamed, or the link picked up a typo
      along the way.
    </p>
    <RouterLink class="not-found-cta" to="/">Back to events</RouterLink>
    <p class="not-found-hint">
      Already booked something?
      <RouterLink class="not-found-link" to="/my-reservations">Your reservations</RouterLink>
      are still where you left them.
    </p>
  </section>
</template>

<style scoped>
.not-found {
  align-items: center;
  display: flex;
  flex-direction: column;
  gap: var(--space-s);
  text-align: center;
}

.not-found-code {
  color: var(--color-accent);
  font-family: var(--font-heading);
  font-size: 4rem;
  font-weight: 700;
  line-height: 1;
  margin: 0;
}

.not-found-icon {
  color: var(--color-text-muted);
}

.not-found-title {
  font-family: var(--font-heading);
  margin: 0;
}

.not-found-text {
  color: var(--color-text-muted);
  margin: 0;
  max-width: 44ch;
}

.not-found-cta {
  background-color: var(--color-accent);
  border-radius: var(--radius-s);
  color: var(--color-background);
  font-weight: 600;
  margin-top: var(--space-xs);
  padding: var(--space-xs) var(--space-m);
  text-decoration: none;
}

.not-found-cta:focus-visible {
  outline: 3px solid var(--color-text);
  outline-offset: 2px;
}

.not-found-hint {
  color: var(--color-text-muted);
  margin: 0;
}

.not-found-link {
  color: var(--color-accent);
}
</style>
