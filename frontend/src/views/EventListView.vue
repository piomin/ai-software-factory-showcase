<script setup lang="ts">
import EventList from '../components/EventList.vue'
import { useEventList } from '../composables/useEventList'

const { events, loading, error, loadEvents } = useEventList()
</script>

<template>
  <EventList :events="events" :loading="loading" :error="error" @retry="loadEvents" />
</template>
