<script setup lang="ts">
/**
 * The QR code of one ticket, rendered in the browser from the ticket code only (Assumption 5).
 * The SVG markup comes from `ticketQrSvg`, which builds it from the boolean module matrix alone,
 * so `v-html` here never receives any text derived from the code. `size` is the square edge in
 * CSS pixels; the ticket screen passes a scannable >= 200 px so the door reader works even when
 * the ticket is photographed at arm's length (req 8.2 of #260).
 */
import { computed } from 'vue'

import { ticketQrSvg } from '../utils/ticketQr'

const props = withDefaults(defineProps<{ code: string; size?: number }>(), { size: 160 })

const svg = computed(() => ticketQrSvg(props.code, props.size))
</script>

<template>
  <span class="ticket-qr" data-testid="ticket-qr" v-html="svg"></span>
</template>

<style scoped>
.ticket-qr {
  display: block;
  margin-top: 0.75rem;
}

.ticket-qr :deep(svg) {
  display: block;
}
</style>
