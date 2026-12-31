<script setup lang="ts">
/**
 * App shell (req 2 of #260): full-width dark column - header, content area, footer - with no global
 * width cap. Each screen declares the column it wants through `meta.layout` in `router.ts`
 * (`wide` for lists, seat maps and organizer tables, `narrow` for forms); the shell only centers
 * that column and pads it, it never caps the page at a fixed width again.
 *
 * The template deliberately has no `id="app"`: `index.html` already mounts the app into
 * `<div id="app">`, and a second element with that id made the browser apply the shell padding twice.
 */
import { computed } from 'vue'
import { useRoute } from 'vue-router'

import AppFooter from './components/AppFooter.vue'
import Header from './components/Header.vue'

const route = useRoute()

const layout = computed<'wide' | 'narrow'>(() => route.meta.layout ?? 'wide')
</script>

<template>
  <div class="app-shell">
    <a class="skip-link" href="#main-content">Skip to content</a>
    <Header />
    <main id="main-content" class="app-content" :class="`app-content--${layout}`">
      <RouterView />
    </main>
    <AppFooter />
  </div>
</template>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  min-height: 100dvh;
}

/* Content column: centered and padded, width from the route's layout meta and nothing else. */
.app-content {
  flex: 1 1 auto;
  margin-inline: auto;
  min-width: 0;
  padding: var(--space-l) var(--space-m) var(--space-xl);
  width: 100%;
}

.app-content--wide {
  max-width: 76rem;
}

.app-content--narrow {
  max-width: 36rem;
}

/* Screens set their own max-width; the shell centers it and stops a wide child from pushing the
   page sideways (N4: no horizontal scrolling between 360px and 1920px). */
.app-content > :deep(*) {
  margin-inline: auto;
  max-width: 100%;
  min-width: 0;
}

/* Keyboard users jump straight past the navigation (2.3). */
.skip-link {
  background-color: var(--color-accent);
  border-radius: var(--radius-s);
  color: var(--color-background);
  left: var(--space-xs);
  padding: var(--space-xs) var(--space-m);
  position: absolute;
  top: var(--space-xs);
  transform: translateY(-200%);
  z-index: 10;
}

.skip-link:focus-visible {
  transform: translateY(0);
}
</style>
