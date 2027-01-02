<script setup lang="ts">
/**
 * App shell (req 2 of #260): full-width dark column - header, content area, footer - with no global
 * width cap. Each screen declares the column it wants through `meta.layout` in `router.ts`
 * (`wide` for lists, seat maps and organizer tables, `narrow` for forms); the shell only centers
 * that column and pads it, it never caps the page at a fixed width again.
 *
 * The one place the shell animates: the outgoing screen is swapped for the incoming one by a
 * `<Transition>` (issue #313, 12.1 of #260), so opening an event from the list reads as a change
 * instead of a hard cut. It is the shell's job precisely because it belongs to no screen - the route
 * is already committed when the animation starts, so it never waits for anything and blocks no
 * input (12.2), and `styles/tokens.css` turns it into an instant swap under reduced motion (12.3).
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
      <Transition name="route-change">
        <RouterView />
      </Transition>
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

/*
 * Route change (12.1 of #260): the incoming screen rises into place in one `--motion-base` beat
 * (200 ms, well inside the 300 ms cap) so opening an event from the list is explained rather than
 * cut. Only the entering screen animates - the outgoing one leaves the flow at once, so two screens
 * never stack and the page never grows mid-animation. The animation runs after the route is
 * committed, the new screen is interactive from the first frame and nothing here delays a submit
 * (12.2); there is no delay on the animation either.
 */
.route-change-enter-active {
  transition:
    opacity var(--motion-base) var(--easing-entrance),
    transform var(--motion-base) var(--easing-entrance);
}

.route-change-enter-from {
  opacity: 0;
  transform: translateY(var(--space-xs));
}

.route-change-leave-active {
  display: none;
}

/*
 * Reduced motion (12.3): the global rule in `tokens.css` already removes the transition, which
 * leaves one frame in the enter state - this one removes that frame too, so the new screen is
 * simply there.
 */
@media (prefers-reduced-motion: reduce) {
  .route-change-enter-from {
    opacity: 1;
    transform: none;
  }
}
</style>
