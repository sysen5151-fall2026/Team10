<script setup lang="ts">
import CaptureFields from '../../components/CaptureFields.vue'
import { emptyCapture, datasetCapture } from '../../captureMetadata'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import AppIcon from '../../components/AppIcon.vue'
import { analysisApi, assetApi, vehicleApi } from '../../api'
import { authenticatedImage, request } from '../../api/request'
import type { Job, Vehicle } from '../../types'
interface Detection { label: string; confidence: number; bbox: number[]; frame?: number }
interface LlmResult { status: string; verificationStatus?: string; model?: string; elapsedSeconds?: number; error?: string }
interface DetectionResult { detections?: Detection[]; detectionCounts?: Record<string, number>; detectedVehicles?: Array<{type:string;count:number}>; warnings?: Array<{level:string;code:string;message:string}>; roadGeometry?: any; visualAttentionRisk?: any; trajectoryPrediction?: any; elapsedSeconds?: number; processedFrames?: number; notice?: string; llm?: LlmResult }
interface SessionResult { job: Job; result: DetectionResult; src: string; width: number; height: number; video: boolean; vehicle: string }
interface DatasetCamera { token: string; timestamp: number; channel: string; url: string; src: string; width: number; height: number }
const capture = ref(emptyCapture())
const vehicles = ref<Vehicle[]>([]), vehicleId = ref(''), media = ref<File>(), preview = ref(''), samplePreview = ref(''), dimensions = ref({ width: 0, height: 0 })
const input = ref<HTMLInputElement>(), busy = ref(false), loading = ref(true), error = ref(''), phase = ref('Waiting'), sessions = ref<SessionResult[]>([]), selected = ref<SessionResult>()
const analysisMode = ref('organization-default')
const datasetBusy = ref(false), datasetScenes = ref<any[]>([]), datasetFrames = ref<any[]>([]), selectedSceneToken = ref(''), selectedFrameToken = ref(''), datasetScene = ref<any>(), datasetFrame = ref<any>(), datasetCameras = ref<DatasetCamera[]>([]), datasetAnnotationCount = ref(0)
let alive = true
const urls = new Set<string>()
function track(url: string) { urls.add(url); return url }
function release(url: string) { URL.revokeObjectURL(url); urls.delete(url) }
const displaySrc = computed(() => selected.value?.src || preview.value || samplePreview.value)
const isVideo = computed(() => selected.value ? selected.value.video : !!media.value?.type.startsWith('video/'))
const result = computed(() => selected.value?.result)
const boxes = computed(() => !isVideo.value ? result.value?.detections || [] : [])
const counts = computed(() => Object.entries(result.value?.detectionCounts || {}).sort((a, b) => b[1] - a[1]))
const total = computed(() => result.value ? counts.value.reduce((sum, [, n]) => sum + n, 0) : null)
const detectedVehicles = computed(() => result.value?.detectedVehicles || Object.entries(result.value?.detectionCounts || {}).filter(([type]) => ['car','truck','bus','motorcycle','bicycle'].includes(type)).map(([type,count]) => ({ type, count })))
const warnings = computed(() => result.value?.warnings || [])
const laneAreaLabel = computed(() => result.value?.roadGeometry?.status === 'AVAILABLE' ? (result.value?.roadGeometry?.method?.startsWith('clrnet') ? 'CLRNet lane area' : 'Classical lane estimate') : result.value?.roadGeometry?.status === 'UNAVAILABLE' ? 'CLRNet not active' : 'Insufficient lane evidence')
function confidence(r?: DetectionResult) { const ds = r?.detections || []; return ds.length ? Math.round(ds.reduce((sum, d) => sum + d.confidence, 0) / ds.length * 100) : null }
const mean = computed(() => confidence(result.value))
const chartItems = computed(() => sessions.value.slice(0, 7).reverse())
const chartPoints = computed(() => chartItems.value.map((s, i) => ({ x: chartItems.value.length === 1 ? 140 : 28 + i * 224 / (chartItems.value.length - 1), y: 115 - (confidence(s.result) || 0) * .9, value: confidence(s.result), id: s.job.id })))
const palette = ['#438aff', '#37b978', '#f5b547', '#9674ee', '#4bb8d9']
function viewResult(session: SessionResult) {
 selected.value = session
 dimensions.value = { width: session.width, height: session.height }
 const detections = Object.values(session.result.detectionCounts || {}).reduce((sum, count) => sum + count, 0)
 phase.value = `Viewing completed result · ${detections} detections`
 window.scrollTo({ top: 0, behavior: 'smooth' })
}
function choose(e: Event) {
 const f = (e.target as HTMLInputElement).files?.[0]; if (!f) return
 if (!f.type.startsWith('image/') && !f.type.startsWith('video/')) { error.value = 'Choose an image or video file'; return }
 capture.value = emptyCapture(); media.value = f; preview.value = track(URL.createObjectURL(f)); selected.value = undefined; dimensions.value = { width: 0, height: 0 }; error.value = ''; phase.value = 'Media ready'
}
function imageLoaded(e: Event) { const img = e.target as HTMLImageElement; dimensions.value = { width: img.naturalWidth, height: img.naturalHeight } }
async function loadDatasetFrame() {
 if (datasetBusy.value) return
 datasetBusy.value = true; error.value = ''
 const old = datasetCameras.value.map(c => c.src); datasetCameras.value = []
 try {
  const pickedScene = datasetScenes.value.find(scene => scene.token === selectedSceneToken.value); if (!pickedScene) throw new Error('Choose a simulated scene')
  const pickedFrame = datasetFrames.value.find(frame => frame.token === selectedFrameToken.value); if (!pickedFrame) throw new Error('Choose a keyframe')
  const sample = await request<any>(`/datasets/samples/${pickedFrame.token}`)
  const cameras = await Promise.all(sample.cameras.map(async (camera: any) => ({ ...camera, src: track(await authenticatedImage(camera.url)) })))
  if (!alive) { cameras.forEach(camera => release(camera.src)); return }
  old.forEach(release); datasetScene.value = pickedScene; datasetFrame.value = pickedFrame
  datasetCameras.value = cameras.sort((a, b) => a.channel.localeCompare(b.channel)); datasetAnnotationCount.value = sample.annotations?.length || 0
  const front = cameras.find(camera => camera.channel === 'CAM_FRONT') || cameras[0]
  if (front && !media.value && !selected.value) samplePreview.value = front.src
  phase.value = `Selected simulated scene frame ready · ${cameras.length} camera views`
 } catch (e) { error.value = (e as Error).message }
 finally { datasetBusy.value = false }
}
async function loadDatasetScene() {
 datasetBusy.value = true; error.value = ''
 try {
  datasetFrames.value = await request<any[]>(`/datasets/scenes/${selectedSceneToken.value}/frames`)
  selectedFrameToken.value = datasetFrames.value[0]?.token || ''
 } catch (e) { error.value = (e as Error).message; datasetFrames.value = [] }
 finally { datasetBusy.value = false }
 if (selectedFrameToken.value) await loadDatasetFrame()
}
async function initializeDataset() {
 try {
  datasetScenes.value = await request<any[]>('/datasets/scenes'); if (!datasetScenes.value.length) throw new Error('No simulated scenes are available')
  selectedSceneToken.value = datasetScenes.value[0].token; await loadDatasetScene()
 } catch (e) { error.value = (e as Error).message }
}
async function useDatasetCamera(camera: DatasetCamera) {
 try {
  const blob = await fetch(camera.src).then(response => { if (!response.ok) throw new Error('Dataset image is unavailable'); return response.blob() })
  capture.value = datasetCapture(camera.timestamp, camera.token)
  media.value = new File([blob], `${datasetScene.value?.name || 'simulated-scene'}-${datasetFrame.value?.token?.slice(0, 8) || 'frame'}-${camera.channel}.jpg`, { type: blob.type || 'image/jpeg' })
  preview.value = track(URL.createObjectURL(blob)); selected.value = undefined
  dimensions.value = { width: camera.width, height: camera.height }; phase.value = `${camera.channel} selected for real YOLO analysis`
  window.scrollTo({ top: 0, behavior: 'smooth' })
 } catch (e) { error.value = (e as Error).message }
}
async function analyzeSixViews() {
 if (datasetCameras.value.length !== 6) { error.value = 'Load a complete six-camera sample first'; return }
 if (!vehicleId.value) { error.value = 'Bind and select a vehicle first'; return }
 datasetBusy.value = true; error.value = ''
 try {
  const order = ['CAM_FRONT_LEFT','CAM_FRONT','CAM_FRONT_RIGHT','CAM_BACK_LEFT','CAM_BACK','CAM_BACK_RIGHT']
  const cameras = order.map(channel => datasetCameras.value.find(camera => camera.channel === channel)).filter(Boolean) as DatasetCamera[]
  const tileWidth = 640, tileHeight = 360, labelHeight = 34
  const canvas = document.createElement('canvas'); canvas.width = tileWidth * 3; canvas.height = (tileHeight + labelHeight) * 2
  const context = canvas.getContext('2d')!; context.fillStyle = '#071727'; context.fillRect(0, 0, canvas.width, canvas.height)
  await Promise.all(cameras.map(async (camera, index) => {
   const image = new Image(); image.src = camera.src; await image.decode()
   const x = index % 3 * tileWidth, y = Math.floor(index / 3) * (tileHeight + labelHeight)
   context.drawImage(image, x, y + labelHeight, tileWidth, tileHeight); context.fillStyle = '#eaf3ff'; context.font = 'bold 22px sans-serif'; context.fillText(camera.channel, x + 12, y + 24)
  }))
  const blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(value => value ? resolve(value) : reject(new Error('Six-view montage encoding failed')), 'image/jpeg', .88))
  capture.value = datasetCapture(datasetFrame.value.timestamp, datasetFrame.value.token)
  media.value = new File([blob], `${datasetScene.value?.name || 'simulated-scene'}-${datasetFrame.value?.token?.slice(0,8) || 'frame'}-six-view.jpg`, { type: 'image/jpeg' })
  preview.value = track(URL.createObjectURL(blob)); selected.value = undefined; dimensions.value = { width: canvas.width, height: canvas.height }
  phase.value = 'Six-view scene ready for company model'; await analyze()
 } catch (e) { error.value = (e as Error).message }
 finally { datasetBusy.value = false }
}
async function analyze() {
 if (busy.value) return
 if (!vehicleId.value) { error.value = 'Bind and select a vehicle first'; return }
 if (!media.value) { input.value?.click(); return }
 busy.value = true; error.value = ''; selected.value = undefined
 const f = media.value, src = preview.value, vehicle = vehicles.value.find(v => v.id === vehicleId.value)?.vehicleCode || '', size = { ...dimensions.value }
 try {
  phase.value = 'Uploading media'; const asset = await assetApi.upload(f, capture.value, true, vehicleId.value); if (!alive) return
  phase.value = analysisMode.value === 'yolo-llm' ? 'YOLO + local LLM analyzing' : analysisMode.value === 'organization-default' ? 'Company model analyzing' : 'YOLO analyzing'; let job = await analysisApi.create(asset.id, analysisMode.value); const deadline = Date.now() + 360000
  while (alive && !['COMPLETED', 'FAILED'].includes(job.status)) { if (Date.now() > deadline) throw new Error('Analysis wait timed out. Check the job status later.'); await new Promise(resolve => setTimeout(resolve, 700)); if (!alive) return; job = await analysisApi.get(job.id) }
  if (!alive) return
  if (job.status === 'FAILED') throw new Error(job.errorMessage || 'Analysis failed. Please try again.')
  const entry: SessionResult = { job, result: JSON.parse(job.resultJson || '{}'), src, ...size, video: f.type.startsWith('video/'), vehicle }
  sessions.value.unshift(entry); selected.value = entry; phase.value = 'Analysis complete'
 } catch (e) { if (alive) { error.value = (e as Error).message; phase.value = 'Analysis incomplete' } }
 finally { if (alive) busy.value = false }
}
onMounted(async () => {
 try { vehicles.value = await vehicleApi.list(); if (!alive) return; vehicleId.value = vehicles.value[0]?.id || '' } catch (e) { if (alive) error.value = (e as Error).message } finally { if (alive) loading.value = false }
 // The user explicitly selects a real dataset scene and synchronized keyframe.
 await initializeDataset()
})
onBeforeUnmount(() => { alive = false; urls.forEach(url => URL.revokeObjectURL(url)) })
</script>

<template>
 <main class="driver-dashboard">
  <div class="dashboard-heading"><div><span class="dashboard-eyebrow">YOUR DRIVE, IN FOCUS</span><h1>Driver Dashboard<span>Driver Dashboard</span></h1><p>See the road environment clearly and keep every perception result traceable.</p></div><RouterLink class="live-link" to="/app/realtime"><AppIcon name="play" :size="15" /> Open Realtime Analysis <AppIcon name="arrow" :size="15" /></RouterLink></div>
  <p v-if="error" class="dashboard-error" role="alert"><AppIcon name="alert" :size="18" />{{ error }}</p>
  <div class="dashboard-top">
   <section class="scene-panel" aria-label="Road view preview">
    <div class="scene-topline"><span class="scene-badge"><i :class="{ processing: busy }"></i>{{ selected ? 'Analysis result' : media ? 'Media preview' : 'Road scene preview' }}</span><span class="scene-resolution">{{ selected ? 'YOLOv8n' : 'FRONT CAMERA' }}<template v-if="dimensions.width"> · {{ dimensions.width }} × {{ dimensions.height }}</template></span></div>
    <div v-if="displaySrc" class="scene-media"><video v-if="isVideo" :src="displaySrc" controls playsinline preload="metadata" /><div v-else class="scene-image"><img :src="displaySrc" alt="Road scene image" @load="imageLoaded" /><svg v-if="(boxes.length || result?.roadGeometry?.polygon) && dimensions.width" class="scene-boxes" :viewBox="`0 0 ${dimensions.width} ${dimensions.height}`"><polygon v-if="result?.roadGeometry?.status==='AVAILABLE'" :points="result.roadGeometry.polygon.map((p:number[])=>p.join(',')).join(' ')" fill="#438aff26" stroke="#438aff" stroke-width="4"/><g v-for="(d, i) in boxes.slice(0, 50)" :key="i"><rect :x="d.bbox[0]" :y="d.bbox[1]" :width="d.bbox[2]-d.bbox[0]" :height="d.bbox[3]-d.bbox[1]" fill="none" :stroke="palette[i % palette.length]" stroke-width="3"/><text :x="d.bbox[0]+4" :y="Math.max(24, d.bbox[1]-7)" :fill="palette[i % palette.length]" stroke="#10203e" stroke-width=".6" font-size="23" font-weight="700">{{ d.label }} {{ Math.round(d.confidence*100) }}%</text></g></svg></div></div>
    <div v-else class="scene-placeholder"><div class="road-grid"></div><AppIcon name="image" :size="42" /><h2>Start the next road segment here</h2><p>Upload a road image or video to view real object detection results</p><button @click="input?.click()" :disabled="busy">Choose Media <AppIcon name="arrow" :size="16" /></button></div>
    <div class="scene-bottomline"><span>{{ selected ? `${selected.vehicle} · ${new Date(selected.job.createdAt).toLocaleTimeString()}` : media?.name || (samplePreview ? 'Multi-view simulated scene · not analyzed yet' : 'Upload media to start analysis') }}</span><span>{{ phase }}</span></div>
   </section>
   <section class="risk-panel dashboard-card"><h2>Visual attention</h2><p>{{ result?.visualAttentionRisk?.level || 'UNKNOWN' }}</p><p>{{ result?.visualAttentionRisk?.reason || 'Run an analysis to see evidence from the perception rules.' }}</p></section>
  </div>
  <section class="analysis-controls dashboard-card"><label class="vehicle-select"><span>Current Vehicle <small>VEHICLE</small></span><div><AppIcon name="car" :size="18" /><select v-model="vehicleId" :disabled="busy || loading" aria-label="Current Vehicle"><option v-if="!vehicles.length" value="">{{ loading ? 'Loading vehicles...' : 'No bound vehicles' }}</option><option v-for="v in vehicles" :key="v.id" :value="v.id">{{ v.modelName }} · {{ v.vehicleCode }}</option></select></div></label><div class="media-upload"><span>Upload Media <small>UPLOAD MEDIA</small></span><input ref="input" type="file" accept="image/*,video/*" :disabled="busy" @change="choose" hidden /><button :disabled="busy" @click="input?.click()"><AppIcon name="upload" :size="17" /><span>{{ media?.name || 'Choose image / video' }}</span></button></div><label class="analysis-mode"><span>Analysis Model <small>MODEL</small></span><select v-model="analysisMode" :disabled="busy"><option value="organization-default">Company Default Model</option><option value="clrnet-yolov8n" disabled>CLRNet Lane Area (runtime not active)</option><option value="yolo-llm">YOLO + Local LLM Text Analysis</option><option value="yolov8n">YOLO Object Detection Only</option></select></label><CaptureFields v-if="media" v-model="capture" :disabled="busy" /><button class="primary start-analysis" :disabled="busy || loading || !vehicleId" @click="analyze"><AppIcon :name="busy ? 'clock' : 'play'" :size="17" />{{ busy ? phase : 'Start Analysis' }}</button><RouterLink v-if="!loading && !vehicles.length" to="/app/vehicles" class="control-note">Bind a vehicle first →</RouterLink><span v-else class="control-note"><AppIcon name="shield" :size="22" />Local LLM text is assistive only<br>Not for vehicle control</span></section>
  <section v-if="result" class="dashboard-card detection-summary"><div class="dashboard-card-title"><h2>Detected Vehicles & System Warnings</h2><span>{{ result.elapsedSeconds || '—' }}s · {{ laneAreaLabel }}</span></div><div class="llm-columns"><article><h3>Vehicles detected</h3><ul><li v-for="vehicle in detectedVehicles" :key="vehicle.type"><b>{{ vehicle.type }}</b> · {{ vehicle.count }} observations</li><li v-if="!detectedVehicles.length">No supported vehicle was detected.</li></ul></article><article><h3>Warnings generated by product</h3><ul><li v-for="warning in warnings" :key="warning.code"><b>{{ warning.level }}</b> · {{ warning.message }}</li><li v-if="!warnings.length">No warning available.</li></ul></article><article><h3>Perception status</h3><ul><li>Lane area: {{ laneAreaLabel }}</li><li>Visual attention: {{ result.visualAttentionRisk?.level || 'UNKNOWN' }}</li><li>Trajectory: {{ result.trajectoryPrediction?.status || 'INSUFFICIENT_EVIDENCE' }}</li></ul></article></div><p class="llm-summary">{{ result.notice }}</p></section>
  <section v-if="result?.llm" class="dashboard-card llm-text-result"><h2>Local LLM analysis</h2><p v-if="result.llm.verificationStatus">UNVERIFIED · Independent review required for model-generated content.</p><p v-else>{{ result.llm.error || result.llm.status }}</p></section>
  <section class="dashboard-card dataset-six-view"><div class="dashboard-card-title"><div><h2>Six-Camera Simulated Scene</h2><p v-if="datasetScene">{{ datasetScene.name }} · frame {{ datasetFrames.findIndex(frame => frame.token === selectedFrameToken) + 1 }} / {{ datasetFrames.length }} · {{ datasetAnnotationCount }} reference objects</p><p v-else>Loading a synchronized simulated driving scene</p></div><button class="primary" :disabled="datasetBusy || busy || datasetCameras.length !== 6 || !vehicleId" @click="analyzeSixViews"><AppIcon name="play" :size="16" />Analyze Complete Scene</button></div><div class="dataset-selectors"><label>Scene<select v-model="selectedSceneToken" :disabled="datasetBusy || busy" @change="loadDatasetScene"><option v-for="sceneOption in datasetScenes" :key="sceneOption.token" :value="sceneOption.token">{{ sceneOption.name }} · {{ sceneOption.nbr_samples }} frames</option></select></label><label>Frame<select v-model="selectedFrameToken" :disabled="datasetBusy || busy" @change="loadDatasetFrame"><option v-for="(frameOption, index) in datasetFrames" :key="frameOption.token" :value="frameOption.token">Frame {{ index + 1 }} · {{ frameOption.token.slice(0, 8) }}</option></select></label></div><p class="dataset-note">Choose an exact scene and synchronized frame. All six views are treated as one reviewable scene; a problem in one camera remains linked to the complete scene.</p><div class="six-camera-grid"><article v-for="camera in datasetCameras" :key="camera.token"><img :src="camera.src" :alt="camera.channel + ' simulated road view'"><div><b>{{ camera.channel }}</b><span>{{ camera.width }} × {{ camera.height }}</span></div><button :disabled="busy || !vehicleId" @click="useDatasetCamera(camera)">Use only this view</button></article></div></section>
  <section class="dashboard-stats"><article class="dashboard-card stat-tile"><i class="stat-icon blue"><AppIcon name="users" :size="24" /></i><div><span>{{ isVideo && result ? 'Total detections' : 'Detected objects' }}</span><strong>{{ total ?? '—' }}<small v-if="total !== null">count</small></strong><p>{{ isVideo && result ? 'Cumulative across frames, not unique objects' : 'Object count in current analysis' }}</p></div></article><article class="dashboard-card stat-tile"><i class="stat-icon blue"><AppIcon name="shield" :size="24" /></i><div><span>Average Detection Confidence</span><strong>{{ mean === null ? '—' : mean + '%' }}</strong><p>Average score for returned objects</p></div></article><article class="dashboard-card stat-tile"><i class="stat-icon amber"><AppIcon name="bolt" :size="24" /></i><div><span>Model Processing Time</span><strong>{{ result?.elapsedSeconds?.toFixed(1) ?? '—' }}<small v-if="result?.elapsedSeconds !== undefined">s</small></strong><p>Model inference time</p></div></article></section>
  <section class="dashboard-bottom"><article class="dashboard-card recent-panel"><div class="dashboard-card-title"><h2>Recent Analyses</h2><span>Current session · {{ sessions.length }} entries</span></div><div class="recent-table"><table><thead><tr><th>Time</th><th>Vehicle</th><th>Media</th><th>Status</th><th>Action</th></tr></thead><tbody><tr v-for="s in sessions.slice(0, 5)" :key="s.job.id" :class="{ 'selected-result-row': selected?.job.id === s.job.id }"><td>{{ new Date(s.job.createdAt).toLocaleTimeString() }}</td><td>{{ s.vehicle }}</td><td>{{ s.video ? 'Video' : 'Image' }}</td><td><span class="complete-tag">Complete</span></td><td><button :disabled="busy" class="text-button" @click="viewResult(s)">{{ selected?.job.id === s.job.id ? 'Viewing Above' : 'View Result' }}</button></td></tr></tbody></table><div v-if="!sessions.length" class="dashboard-empty"><AppIcon name="clock" :size="27" /><b>No analysis records yet</b><p>After your first analysis, current-session results will appear here</p></div></div></article>
   <article class="dashboard-card trend-panel"><div class="dashboard-card-title"><h2>Detection Confidence Trend</h2><span>Last 7</span></div><div class="trend-chart"><svg viewBox="0 0 280 150" role="img" aria-label="Current-session average detection confidence trend"><g stroke="#e6edf7" stroke-width="1"><path d="M28 25H265M28 70H265M28 115H265M28 20V120M84 20V120M140 20V120M196 20V120M252 20V120"/></g><g fill="#7c8da9" font-size="9"><text x="0" y="29">100</text><text x="7" y="74">50</text><text x="13" y="119">0</text></g><polyline v-if="chartPoints.length > 1" :points="chartPoints.filter(p => p.value !== null).map(p => `${p.x},${p.y}`).join(' ')" fill="none" stroke="#347dff" stroke-width="2.5"/><g v-for="(p, i) in chartPoints" :key="p.id"><circle v-if="p.value !== null" :cx="p.x" :cy="p.y" r="4" fill="#347dff" stroke="white" stroke-width="2"><title>{{ p.value }}%</title></circle><text :x="p.x" y="140" text-anchor="middle" font-size="9" fill="#7c8da9">{{ i+1 }}</text></g><text v-if="!chartPoints.length" x="145" y="76" text-anchor="middle" font-size="12" fill="#8b9bb5">Waiting for data</text></svg></div><p class="chart-legend"><i></i>Average object detection confidence<span>Not a risk probability</span></p></article>
   <article class="dashboard-card objects-panel"><div class="dashboard-card-title"><h2>Detected Object Distribution</h2><span>Current Result</span></div><div v-if="counts.length" class="object-bars"><div v-for="([label, n], i) in counts.slice(0, 6)" :key="label" class="object-bar"><span :title="label">{{ label }}</span><div><i :style="{ width: `${n / Math.max(...counts.map(c => c[1])) * 100}%`, background: palette[i % palette.length] }"></i></div><b>{{ n }}</b></div></div><div v-else class="dashboard-empty"><AppIcon name="grid" :size="27" /><b>{{ result ? 'No objects detected' : 'Waiting for object detection' }}</b><p>{{ result ? 'Try a clearer road view' : 'Categories and counts appear after analysis' }}</p></div></article>
  </section><footer class="dashboard-footer"><span>DRIVESCOPE LIVE <i>·</i> Connect road evidence to every decision</span><span>Assistive analysis only · Always stay focused on driving</span></footer>
 </main>
</template>
