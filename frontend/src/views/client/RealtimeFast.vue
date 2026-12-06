<script setup lang="ts">
import CaptureFields from '../../components/CaptureFields.vue'
import { emptyCapture, frameCapture } from '../../captureMetadata'
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { assetApi, analysisApi, realtimeApi, vehicleApi } from '../../api'
import { authStore } from '../../stores/auth'
import type { Job, Vehicle } from '../../types'

const capture = ref(emptyCapture())
const preview = ref<HTMLVideoElement>(), input = ref<HTMLInputElement>(), file = ref<File>(), vehicles = ref<Vehicle[]>([]), vehicleId = ref('')
const interval = ref(.5), running = ref(false), busy = ref(false), error = ref(''), phase = ref('Not started'), last = ref<any>(), frames = ref<any[]>([]), alive = ref(true)
let url = '', generation = 0, laneBusy = false, lastLaneSample = -10
const driver = computed(() => authStore.user?.role === 'DRIVER')
function stop() { generation++; running.value = false; busy.value = false; if (preview.value) { preview.value.pause(); preview.value.srcObject = null } if (url) { URL.revokeObjectURL(url); url = '' } phase.value = 'Sampling stopped' }
function clearFrames() {
  const sources = new Set<string>(frames.value.map(frame => frame.src))
  if (last.value) sources.add(last.value.src)
  sources.forEach(src => URL.revokeObjectURL(src))
  frames.value = []
  last.value = undefined
}
function choose(e: Event) {
  stop()
  clearFrames()
  error.value = ''
  capture.value = emptyCapture()
  file.value = (e.target as HTMLInputElement).files?.[0]
}
function loaded(video:HTMLVideoElement){return new Promise<void>((resolve,reject)=>{if(video.readyState>=2){resolve();return}const ok=()=>{cleanup();resolve()},bad=()=>{cleanup();reject(new Error('Video cannot be decoded'))},cleanup=()=>{video.removeEventListener('loadeddata',ok);video.removeEventListener('error',bad)};video.addEventListener('loadeddata',ok);video.addEventListener('error',bad)})}
function distance(d: any, height: number) { const area = Math.max(0, (d.bbox[2] - d.bbox[0]) * (d.bbox[3] - d.bbox[1])) / (height * height); return area > .12 ? 'NEAR' : area > .035 ? 'MEDIUM' : area > .008 ? 'FAR' : 'UNKNOWN' }
function frontVehicles(result: any, width: number, height: number) { return (result.detections || []).filter((d: any) => ['car', 'truck', 'bus', 'motorcycle'].includes(d.label) && d.bbox[1] + (d.bbox[3] - d.bbox[1]) * .5 < height * .75).slice(0, 8).map((d: any) => ({ label: d.label, distance: distance(d, height), side: ((d.bbox[0] + d.bbox[2]) / 2) < width * .4 ? 'LEFT' : ((d.bbox[0] + d.bbox[2]) / 2) > width * .6 ? 'RIGHT' : 'CENTER', confidence: d.confidence })) }
async function wait(job: Job, g: number, timeoutMs = 15000) { const deadline=Date.now()+timeoutMs; while (alive.value && g === generation && Date.now()<deadline && !['COMPLETED', 'FAILED'].includes(job.status)) { await new Promise(r => setTimeout(r, 200)); job = await analysisApi.get(job.id) } return job }
function updateFrame(id:string, changes:any){const f=frames.value.find(item=>item.job.id===id);if(f)Object.assign(f,changes)}
async function refineFrame(assetId: string, g: number) {
  laneBusy = true
  updateFrame(assetId, { clrnetStatus: 'PROCESSING', llmStatus: 'QUEUED' })
  try {
    const job = await wait(await analysisApi.create(assetId, 'clrnet-yolov8n'), g, 180000)
    if (g !== generation) return
    if (job.status === 'COMPLETED' && job.resultJson) {
      const geometry = JSON.parse(job.resultJson).roadGeometry
      updateFrame(assetId, { clrnetStatus: geometry?.status || 'UNAVAILABLE', clrnetGeometry: geometry })
    } else {
      updateFrame(assetId, { clrnetStatus: job.status === 'FAILED' ? 'FAILED' : 'TIMED_OUT', clrnetError: job.errorMessage })
    }
  } catch (e) {
    if (g !== generation) return
    updateFrame(assetId, { clrnetStatus: 'FAILED', clrnetError: (e as Error).message })
  }
  updateFrame(assetId, { llmStatus: 'PROCESSING' })
  try {
    const job = await wait(await analysisApi.create(assetId, 'yolo-llm'), g, 240000)
    if (g !== generation) return
    if (job.status === 'COMPLETED' && job.resultJson) {
      const llm = JSON.parse(job.resultJson).llm
      updateFrame(assetId, { llmStatus: llm?.status || 'UNAVAILABLE', llm })
    } else {
      updateFrame(assetId, { llmStatus: job.status === 'FAILED' ? 'FAILED' : 'TIMED_OUT', llmError: job.errorMessage })
    }
  } catch (e) {
    if (g === generation) updateFrame(assetId, { llmStatus: 'FAILED', llmError: (e as Error).message })
  } finally {
    if (g === generation) laneBusy = false
  }
}

async function start() {
  error.value = ''
  if (driver.value && !vehicleId.value) { error.value = 'Bind and select a vehicle first'; return }
  if (!file.value) { error.value = 'Choose a local video first'; return }
  stop()
  clearFrames()
  laneBusy = false
  lastLaneSample = -10
  const g = ++generation
  let analyzed = 0, skipped = 0
  busy.value = true
  phase.value = 'Opening video'
  try {
    await nextTick()
    if (g !== generation) return
    const video = preview.value!
    url = URL.createObjectURL(file.value)
    video.src = url
    await loaded(video)
    if (g !== generation) return
    video.currentTime = 0
    running.value = true
    await video.play()
    while (alive.value && running.value && g === generation && !video.ended) {
      const sampledAt = video.currentTime
      const canvas = document.createElement('canvas')
      const scale = Math.min(1, 1280 / video.videoWidth)
      canvas.width = Math.round(video.videoWidth * scale)
      canvas.height = Math.round(video.videoHeight * scale)
      canvas.getContext('2d')!.drawImage(video, 0, 0, canvas.width, canvas.height)
      const blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(
        data => data ? resolve(data) : reject(new Error('Frame encoding failed')), 'image/jpeg', .82))
      if (g !== generation) return
      phase.value = `YOLO detecting latest frame · sampled at ${sampledAt.toFixed(1)}s`
      const image = new File([blob], `live-${Date.now()}.jpg`, { type: 'image/jpeg' })
      const asset = await assetApi.upload(image, frameCapture(capture.value, sampledAt), true, driver.value ? vehicleId.value : '')
      if (g !== generation) return
      let result
      try {
        result = await realtimeApi.frame(asset.id)
      } catch (e) {
        if (g !== generation) return
        if (!(e instanceof Error) || e.message !== 'Worker busy; retry later') throw e
        skipped++
        phase.value = 'Worker busy · sampling the next frame'
        await new Promise(resolve => setTimeout(resolve, 250))
        continue
      }
      if (g !== generation) return
      analyzed++
      const frame = { src: URL.createObjectURL(blob), width: canvas.width, height: canvas.height, videoTime: sampledAt,
        job: { id: asset.id }, result, laneModel: result.roadGeometry?.method || 'Fast CPU lane estimate',
        frontVehicles: frontVehicles(result, canvas.width, canvas.height) }
      const previous = last.value
      last.value = frame
      if (previous && !frames.value.some(item => item.src === previous.src)) URL.revokeObjectURL(previous.src)
      phase.value = `YOLO live overlay updated · ${sampledAt.toFixed(1)}s`
      if (!laneBusy && sampledAt - lastLaneSample >= 2) {
        lastLaneSample = sampledAt
        frames.value.unshift(frame)
        if (frames.value.length > 12) {
          const removed = frames.value.pop()
          if (removed && removed.src !== last.value.src) URL.revokeObjectURL(removed.src)
        }
        void refineFrame(asset.id, g)
      }
      await new Promise(resolve => setTimeout(resolve, Math.max(.1, Number(interval.value) || .5) * 1000))
    }
    if (g === generation) {
      if (analyzed === 0) throw new Error(skipped ? 'No frames were analyzed. The worker was busy throughout playback.' : 'The video ended before a frame could be analyzed.')
      phase.value = skipped ? `Playback ended · ${analyzed} frame(s) analyzed, ${skipped} skipped while the worker was busy` : `Playback ended · ${analyzed} frame(s) analyzed`
    }
  } catch (e) {
    if (g === generation) {
      error.value = (e as Error).message
      phase.value = `Analysis stopped · ${analyzed} frame(s) analyzed`
      preview.value?.pause()
    }
  } finally {
    if (g === generation) { busy.value = false; running.value = false }
  }
}
onMounted(async () => { try { vehicles.value = await vehicleApi.list(); vehicleId.value = vehicles.value[0]?.id || '' } catch (e) { error.value = (e as Error).message } })
onBeforeUnmount(() => { alive.value = false; stop(); clearFrames() })
</script>
<template><main><div class="page-head"><span class="eyebrow">LIVE CV STREAM</span><h1>Realtime Analysis</h1><p>Live YOLO boxes stay on the playing video. Lane results appear in sampled frames below.</p></div><p v-if="error" class="error" role="alert">{{error}}</p><section class="card form-row"><label>Local Video<input ref="input" class="hidden-file" type="file" accept="video/mp4,video/webm,video/quicktime" @change="choose"><button type="button" @click="input?.click()">{{file?.name||'Choose video'}}</button></label><CaptureFields v-if="file" v-model="capture" :disabled="busy || running" /><label>Interval (seconds)<input type="number" min="0.1" max="10" step="0.1" v-model.number="interval"></label><label v-if="driver">Vehicle<select v-model="vehicleId"><option v-for="v in vehicles" :value="v.id">{{v.vehicleCode}}</option></select></label><button class="primary" :disabled="running||busy||!file" @click="start">{{busy?'YOLO live detection running…':'Start Live Analysis'}}</button><button :disabled="!running&&!busy" @click="stop">Stop</button></section><section class="card video-stage"><div class="live-player"><video ref="preview" muted playsinline controls></video><svg v-if="last" class="live-overlay" :viewBox="`0 0 ${last.width} ${last.height}`" preserveAspectRatio="none"><g v-for="(d,i) in last.result.detections?.slice(0,50)" :key="i"><rect :x="d.bbox[0]" :y="d.bbox[1]" :width="d.bbox[2]-d.bbox[0]" :height="d.bbox[3]-d.bbox[1]" fill="none" stroke="#65f3ad" stroke-width="4"/><text :x="d.bbox[0]" :y="Math.max(24,d.bbox[1]-6)" fill="#65f3ad" stroke="#07130f" stroke-width=".7" font-size="22" font-weight="700">{{d.label}} {{Math.round(d.confidence*100)}}%</text></g></svg></div><p><b>{{phase}}</b><span v-if="last"> · latest result {{last.videoTime.toFixed(1)}}s</span></p><div v-if="last" class="chips"><span v-for="(n,label) in last.result.detectionCounts" :key="label">{{label}}: {{n}}</span></div></section><section v-if="frames.length" class="card"><h2>Sampled Lane Frames</h2><p>Selected frames receive CLRNet lane detection and language-model analysis. Results update here while live YOLO continues.</p><div class="frame-grid"><article v-for="f in frames" :key="f.job.id" class="sample"><div class="sample-image"><img :src="f.src"><svg :viewBox="`0 0 ${f.width} ${f.height}`"><polygon v-if="f.result.roadGeometry?.status==='AVAILABLE'" :points="f.result.roadGeometry.polygon.map((p:number[])=>p.join(',')).join(' ')" fill="#2975fa33" stroke="#2975fa" stroke-width="5"/><g v-for="(line,name) in f.result.roadGeometry?.laneLines" :key="name"><polyline :points="line.map((p:number[])=>p.join(',')).join(' ')" fill="none" stroke="#ff9f1c" stroke-width="6"/></g><g v-for="(d,i) in f.result.detections?.slice(0,30)" :key="i"><rect :x="d.bbox[0]" :y="d.bbox[1]" :width="d.bbox[2]-d.bbox[0]" :height="d.bbox[3]-d.bbox[1]" fill="none" stroke="#65f3ad" stroke-width="3"/></g></svg></div><b>{{f.videoTime.toFixed(1)}}s · {{f.result.roadGeometry?.status||'NOT_ASSESSED'}}</b><small>{{f.laneModel}}</small><p>{{f.result.roadGeometry?.reason}}</p><h3>CLRNet · {{f.clrnetStatus||'NOT_SAMPLED'}}</h3><div v-if="f.clrnetGeometry" class="sample-image"><img :src="f.src"><svg :viewBox="`0 0 ${f.width} ${f.height}`"><polyline v-for="(line,i) in (f.clrnetGeometry.lanes||Object.values(f.clrnetGeometry.laneLines||{}))" :key="i" :points="line.map((p:number[])=>p.join(',')).join(' ')" fill="none" stroke="#ff9f1c" stroke-width="6"/></svg></div><p>{{f.clrnetGeometry?.reason||f.clrnetError}}</p><h3>Vision LLM · {{f.llmStatus||'NOT_SAMPLED'}}</h3><p>{{f.llm?.verificationStatus||f.llm?.error||f.llmError||'No model interpretation available.'}}</p></article></div></section></main></template>
<style scoped>.video-stage{margin-top:18px}.live-player{position:relative;max-width:1100px;margin:auto}.video-stage video{display:block;width:100%;max-height:65vh;background:#07130f;border-radius:10px}.live-overlay{position:absolute;inset:0;width:100%;height:100%;pointer-events:none;z-index:2}.video-stage span{color:#60799b}.chips{display:flex;gap:8px;flex-wrap:wrap;margin:14px 0}.chips span{padding:8px 12px;border:1px solid #dce6f3;border-radius:18px;color:#36577f}.frame-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(320px,1fr));gap:16px}.sample{border:1px solid #dce6f3;border-radius:12px;padding:12px}.sample-image{position:relative;margin-bottom:10px}.sample-image img{display:block;width:100%;border-radius:8px}.sample-image svg{position:absolute;inset:0;width:100%;height:100%}.sample small{display:block;color:#60799b;margin:5px 0}.sample p{font-size:14px;color:#60799b}.hidden-file{position:absolute;width:1px;height:1px;opacity:0;pointer-events:none}</style>
