<script setup lang="ts">
import CaptureFields from '../../components/CaptureFields.vue'
import { emptyCapture } from '../../captureMetadata'
import { computed, onMounted, ref } from 'vue'
import { vehicleApi, assetApi } from '../../api'
import { authStore } from '../../stores/auth'
import type { Asset } from '../../types'

const capture = ref(emptyCapture())
const assets = ref<Asset[]>([])
const file = ref<File>()
const fileInput = ref<HTMLInputElement>()
const vehicleId=ref('')
const vehicles=ref<any[]>([])
const temporary = ref(false)
const busy = ref(false)
const error = ref('')
const pageTitle = computed(() => ({ ADMIN: 'All Images and Videos', DRIVER: 'My Images and Videos', ENTERPRISE_ADMIN: 'Enterprise Images and Videos', RESEARCHER: 'Test Data', REVIEWER: 'Pending Review Content' }[(authStore.user?.role || 'DRIVER')]))
async function load(): Promise<void> { assets.value = await assetApi.list(); vehicles.value=await vehicleApi.list(); if(authStore.user?.role==='DRIVER')vehicleId.value ||= vehicles.value[0]?.id||'' }
async function upload(): Promise<void> {
  if (!file.value) return
  busy.value = true; error.value = ''
  try { await assetApi.upload(file.value, capture.value, temporary.value, vehicleId.value); await load() }
  catch (exception) { error.value = (exception as Error).message }
  finally { busy.value = false }
}
function chooseFile(event: Event): void { capture.value = emptyCapture(); file.value = (event.target as HTMLInputElement).files?.[0] }
onMounted(()=>load().catch(e=>error.value=e.message))
</script>

<template>
  <main>
    <div class="page-head"><span class="eyebrow">IMAGES AND VIDEOS</span><h1>{{ pageTitle }}</h1><p>This area stores images, videos, and multi-view simulated scene content.</p></div>
    <section class="card upload"><div><h2>Upload Image or Video</h2><p>JPEG, PNG, WebP, H.264 MP4/MOV, or AVI. Up to 1920 × 1080 and 500 MiB per file.</p></div><select v-model="vehicleId"><option value="">No vehicle link (staff data)</option><option v-for="v in vehicles" :value="v.id">{{v.vehicleCode}}</option></select><input ref="fileInput" class="sr-only-file" type="file" accept="image/*,video/*" @change="chooseFile"><button type="button" class="file-picker" @click="fileInput?.click()">{{ file?.name || 'Choose file' }}</button><CaptureFields v-if="file" v-model="capture" :disabled="busy" /><label class="check"><input v-model="temporary" type="checkbox"> Temporary file (cleaned after 24 hours)</label><button class="primary" :disabled="!file || busy" @click="upload">{{ busy ? 'Uploading...' : 'Secure Upload' }}</button><p v-if="error" class="error">{{ error }}</p></section>
    <section class="card"><div class="table-head"><h2>{{ authStore.user?.role === 'ADMIN' ? 'All Content' : 'Visible Content' }}</h2><span>{{ assets.length }} items</span></div><div class="table"><div class="tr th"><span>Name</span><span>Type</span><span>Source</span><span>{{ authStore.user?.role === 'ADMIN' ? 'Owner / Organization' : 'Size' }}</span><span>Created At</span></div><div v-for="asset in assets" :key="asset.id" class="tr"><span><b>{{ asset.originalName }}</b><small>{{ asset.datasetVersion || 'User upload' }}</small></span><span>{{ asset.type }}</span><span class="tag">{{ asset.scope }}</span><span v-if="authStore.user?.role === 'ADMIN'">{{ asset.ownerName }}<small>{{ asset.organization || 'Personal Workspace' }}</small></span><span v-else>{{ (asset.sizeBytes / 1048576).toFixed(1) }} MB</span><span>{{ new Date(asset.createdAt).toLocaleString() }}</span></div><p v-if="!assets.length" class="empty">No content yet. Upload an image to try the demo.</p></div></section>
  </main>
</template>
