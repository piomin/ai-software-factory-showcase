<script setup lang="ts">
// Placeholder booking detail screen; payment and status handling are added by a later task.
import { useRoute } from 'vue-router'

const route = useRoute()
</script>

<template>
  <section class="placeholder">
    <h2>Booking {{ route.params.id }}</h2>
    <p>Booking details coming soon.</p>
  </section>
</template>
