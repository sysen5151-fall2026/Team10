<script setup lang="ts">
import type { CaptureMetadata } from '../captureMetadata'

const capture = defineModel<CaptureMetadata>({ required: true })
defineProps<{ disabled?: boolean }>()
</script>

<template>
  <label>Capture time (with UTC offset)
    <input v-model.trim="capture.capturedAt" name="capturedAt" placeholder="2026-01-03T09:08:07Z" required :disabled="disabled">
  </label>
  <label>Capture source ID
    <input v-model.trim="capture.sourceId" name="sourceId" placeholder="Camera or recording ID" maxlength="255" required :disabled="disabled">
  </label>
</template>
