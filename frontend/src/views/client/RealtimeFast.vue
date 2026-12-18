<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { assetApi, analysisApi, realtimeApi, vehicleApi } from '../../api'
import { authStore } from '../../stores/auth'
import type { Job, Vehicle } from '../../types'

const preview = ref<HTMLVideoElement>(), input = ref<HTMLInputElement>(), source = ref('video'), file = ref<File>(), vehicles = ref<Vehicle[]>([]), vehicleId = ref('')
const interval = ref(.5), running = ref(false), busy = ref(false), error = ref(''), phase = ref('Not started'), last = ref<any>(), frames = ref<any[]>([]), alive = ref(true)
let url = '', timer: number | undefined, generation = 0, laneBusy = false, lastLaneSample = -10
const driver = computed(() => authStore.user?.role === 'DRIVER')
function stop() { generation++; running.value = false; busy.value = false; if (timer) clearTimeout(timer); if (preview.value) { preview.value.pause(); preview.value.srcObject = null } if (url) { URL.revokeObjectURL(url); url = '' } phase.value = 'Sampling stopped' }
function choose(e: Event) { stop(); file.value = (e.target as HTMLInputElement).files?.[0] }
function loaded(video:HTMLVideoElement){return new Promise<void>((resolve,reject)=>{if(video.readyState>=2){resolve();return}const ok=()=>{cleanup();resolve()},bad=()=>{cleanup();reject(new Error('Video cannot be decoded'))},cleanup=()=>{video.removeEventListener('loadeddata',ok);video.removeEventListener('error',bad)};video.addEventListener('loadeddata',ok);video.addEventListener('error',bad)})}
function distance(d: any, height: number) { const area = Math.max(0, (d.bbox[2] - d.bbox[0]) * (d.bbox[3] - d.bbox[1])) / (height * height); return area > .12 ? 'NEAR' : area > .035 ? 'MEDIUM' : area > .008 ? 'FAR' : 'UNKNOWN' }
function frontVehicles(result: any, width: number, height: number) { return (result.detections || []).filter((d: any) => ['car', 'truck', 'bus', 'motorcycle'].includes(d.label) && d.bbox[1] + (d.bbox[3] - d.bbox[1]) * .5 < height * .75).slice(0, 8).map((d: any) => ({ label: d.label, distance: distance(d, height), side: ((d.bbox[0] + d.bbox[2]) / 2) < width * .4 ? 'LEFT' : ((d.bbox[0] + d.bbox[2]) / 2) > width * .6 ? 'RIGHT' : 'CENTER', confidence: d.confidence })) }
async function wait(job: Job, g: number, timeoutMs = 15000) { const deadline=Date.now()+timeoutMs; while (alive.value && g === generation && Date.now()<deadline && !['COMPLETED', 'FAILED'].includes(job.status)) { await new Promise(r => setTimeout(r, 200)); job = await analysisApi.get(job.id) } return job }
function updateFrame(id:string, changes:any){const f=frames.value.find(item=>item.job.id===id);if(f)Object.assign(f,changes)}
async function runRefinement(assetId: string, modelKey: 'clrnet-yolov8n' | 'yolo-llm', g: number) {
  const lane = modelKey === 'clrnet-yolov8n'
  try {
    const job = await wait(await analysisApi.create(assetId, modelKey), g, lane ? 180000 : 240000)
    if (job.status === 'FAILED') return { status: 'FAILED', error: job.errorMessage }
    if (job.status !== 'COMPLETED') return { status: 'TIMED_OUT' }
    const result = JSON.parse(job.resultJson || '{}')
    const data = lane ? result.roadGeometry : result.llm
    if (!data?.status || data.status === 'UNAVAILABLE') {
      return { status: 'UNAVAILABLE', error: data?.warning || data?.error || data?.reason }
    }
    return { status: data.status, data }
  } catch (e) {
    return { status: 'FAILED', error: (e as Error).message }
  }
}

async function refineFrame(assetId: string, g: number) {
  laneBusy = true
  updateFrame(assetId, { clrnetStatus: 'QUEUED', llmStatus: 'QUEUED' })
  try {
    // The jobs endpoint still checks publication if release discovery is unavailable.
    const published = await analysisApi.publishedPipelines().catch(() => undefined)
    if (g !== generation) return
    if (published && !published.includes('clrnet-yolov8n')) {
      updateFrame(assetId, { clrnetStatus: 'UNAVAILABLE', clrnetError: 'No published CLRNet release.' })
    } else {
      updateFrame(assetId, { clrnetStatus: 'PROCESSING' })
      const lane = await runRefinement(assetId, 'clrnet-yolov8n', g)
      if (g !== generation) return
      updateFrame(assetId, { clrnetStatus: lane.status, clrnetGeometry: lane.data, clrnetError: lane.error })
    }

    if (published && !published.includes('yolo-llm')) {
      updateFrame(assetId, { llmStatus: 'UNAVAILABLE', llmError: 'No published local LLM release.' })
      return
    }
    updateFrame(assetId, { llmStatus: 'PROCESSING' })
    const text = await runRefinement(assetId, 'yolo-llm', g)
    if (g !== generation) return
    updateFrame(assetId, { llmStatus: text.status, llm: text.data, llmError: text.error })
  } finally {
    if (g === generation) laneBusy = false
  }
}
async function start() { error.value = ''; if (driver.value && !vehicleId.value) { error.value = 'Bind and select a vehicle first'; return } if (!file.value) { error.value = 'Choose a local video first'; return } stop(); frames.value.forEach(f=>URL.revokeObjectURL(f.src)); frames.value=[]; last.value=undefined; laneBusy=false;lastLaneSample=-10; const g = ++generation; busy.value = true; phase.value = 'Opening video'; try { await nextTick(); const video = preview.value!; url = URL.createObjectURL(file.value); video.src = url; await loaded(video); video.currentTime=0; running.value = true; await video.play(); while (alive.value && running.value && g === generation && !video.ended) { const sampledAt=video.currentTime; const canvas = document.createElement('canvas'); const scale = Math.min(1, 1280 / video.videoWidth); canvas.width = Math.round(video.videoWidth * scale); canvas.height = Math.round(video.videoHeight * scale); canvas.getContext('2d')!.drawImage(video, 0, 0, canvas.width, canvas.height); const blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(b => b ? resolve(b) : reject(new Error('Frame encoding failed')), 'image/jpeg', .82)); phase.value = `YOLO detecting latest frame · sampled at ${sampledAt.toFixed(1)}s`; const asset = await assetApi.upload(new File([blob], `live-${Date.now()}.jpg`, { type: 'image/jpeg' }), true, driver.value ? vehicleId.value : ''); let result:any;try{result=await realtimeApi.frame(asset.id)}catch{phase.value='Model busy · video continues · retrying latest frame';await new Promise(r=>setTimeout(r,250));continue} if (g !== generation) break; const frame = { src: URL.createObjectURL(blob), width: canvas.width, height: canvas.height, videoTime: sampledAt, job:{id:asset.id}, result, laneModel: result.roadGeometry?.method||'Fast CPU lane estimate', frontVehicles: frontVehicles(result, canvas.width, canvas.height) }; const previous=last.value; last.value=frame; if(previous&&!frames.value.some(f=>f.src===previous.src))URL.revokeObjectURL(previous.src); phase.value = `YOLO live overlay updated · ${sampledAt.toFixed(1)}s`; if(!laneBusy&&sampledAt-lastLaneSample>=2){lastLaneSample=sampledAt;frames.value.unshift(frame);if(frames.value.length>12){const removed=frames.value.pop();if(removed&&removed.src!==last.value.src)URL.revokeObjectURL(removed.src)}void refineFrame(asset.id,g)} const delay=Math.max(.1,Number(interval.value)||.5)*1000; await new Promise(r=>{timer=window.setTimeout(r,delay)}) } } catch (e) { if (g === generation) error.value = (e as Error).message } finally { if (g === generation) { busy.value = false; running.value=false; phase.value=error.value?'Stopped with error':'Video processing complete' } } }
function videoEnded() { return !preview.value || preview.value.ended }
onMounted(async () => { try { vehicles.value = await vehicleApi.list(); vehicleId.value = vehicles.value[0]?.id || '' } catch (e) { error.value = (e as Error).message } })
onBeforeUnmount(() => { alive.value = false; stop(); frames.value.forEach(f=>URL.revokeObjectURL(f.src)) })
</script>
<template><main><div class="page-head"><span class="eyebrow">LIVE CV STREAM</span><h1>Realtime Analysis</h1><p>Live YOLO boxes stay on the playing video. Lane results appear in sampled frames below.</p></div><p v-if="error" class="error">{{error}}</p><section class="card form-row"><label>Local Video<input ref="input" class="hidden-file" type="file" accept="video/mp4,video/webm,video/quicktime" @change="choose"><button type="button" @click="input?.click()">{{file?.name||'Choose video'}}</button></label><label>Interval (seconds)<input type="number" min="0.1" max="10" step="0.1" v-model.number="interval"></label><label v-if="driver">Vehicle<select v-model="vehicleId"><option v-for="v in vehicles" :value="v.id">{{v.vehicleCode}}</option></select></label><button class="primary" :disabled="running||busy||!file" @click="start">{{busy?'YOLO live detection running…':'Start Live Analysis'}}</button><button :disabled="!running&&!busy" @click="stop">Stop</button></section><section class="card video-stage"><div class="live-player"><video ref="preview" muted playsinline controls></video><svg v-if="last" class="live-overlay" :viewBox="`0 0 ${last.width} ${last.height}`" preserveAspectRatio="none"><g v-for="(d,i) in last.result.detections?.slice(0,50)" :key="i"><rect :x="d.bbox[0]" :y="d.bbox[1]" :width="d.bbox[2]-d.bbox[0]" :height="d.bbox[3]-d.bbox[1]" fill="none" stroke="#65f3ad" stroke-width="4"/><text :x="d.bbox[0]" :y="Math.max(24,d.bbox[1]-6)" fill="#65f3ad" stroke="#07130f" stroke-width=".7" font-size="22" font-weight="700">{{d.label}} {{Math.round(d.confidence*100)}}%</text></g></svg></div><p><b>{{phase}}</b><span v-if="last"> · latest result {{last.videoTime.toFixed(1)}}s</span></p><div v-if="last" class="chips"><span v-for="(n,label) in last.result.detectionCounts" :key="label">{{label}}: {{n}}</span></div></section><section v-if="frames.length" class="card"><h2>Sampled Lane Frames</h2><p>Selected frames use the published lane and local LLM models. Local LLM analysis can run even when CLRNet is unavailable.</p><div class="frame-grid"><article v-for="f in frames" :key="f.job.id" class="sample"><div class="sample-image"><img :src="f.src"><svg :viewBox="`0 0 ${f.width} ${f.height}`"><polygon v-if="f.result.roadGeometry?.status==='AVAILABLE'" :points="f.result.roadGeometry.polygon.map((p:number[])=>p.join(',')).join(' ')" fill="#2975fa33" stroke="#2975fa" stroke-width="5"/><g v-for="(line,name) in f.result.roadGeometry?.laneLines" :key="name"><polyline :points="line.map((p:number[])=>p.join(',')).join(' ')" fill="none" stroke="#ff9f1c" stroke-width="6"/></g><g v-for="(d,i) in f.result.detections?.slice(0,30)" :key="i"><rect :x="d.bbox[0]" :y="d.bbox[1]" :width="d.bbox[2]-d.bbox[0]" :height="d.bbox[3]-d.bbox[1]" fill="none" stroke="#65f3ad" stroke-width="3"/></g></svg></div><b>{{f.videoTime.toFixed(1)}}s · {{f.result.roadGeometry?.status||'NOT_ASSESSED'}}</b><small>{{f.laneModel}}</small><p>{{f.result.roadGeometry?.reason}}</p><h3>CLRNet · {{f.clrnetStatus||'NOT_SAMPLED'}}</h3><div v-if="f.clrnetGeometry" class="sample-image"><img :src="f.src"><svg :viewBox="`0 0 ${f.width} ${f.height}`"><polyline v-for="(line,i) in (f.clrnetGeometry.lanes||Object.values(f.clrnetGeometry.laneLines||{}))" :key="i" :points="line.map((p:number[])=>p.join(',')).join(' ')" fill="none" stroke="#ff9f1c" stroke-width="6"/></svg></div><p>{{f.clrnetGeometry?.reason||f.clrnetError}}</p><h3>Local LLM · {{f.llmStatus||'NOT_SAMPLED'}}</h3><p>{{f.llm?.verificationStatus||f.llm?.error||f.llmError||'No model interpretation available.'}}</p></article></div></section></main></template>
<style scoped>.video-stage{margin-top:18px}.live-player{position:relative;max-width:1100px;margin:auto}.video-stage video{display:block;width:100%;max-height:65vh;background:#07130f;border-radius:10px}.live-overlay{position:absolute;inset:0;width:100%;height:100%;pointer-events:none;z-index:2}.video-stage span{color:#60799b}.chips{display:flex;gap:8px;flex-wrap:wrap;margin:14px 0}.chips span{padding:8px 12px;border:1px solid #dce6f3;border-radius:18px;color:#36577f}.frame-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(320px,1fr));gap:16px}.sample{border:1px solid #dce6f3;border-radius:12px;padding:12px}.sample-image{position:relative;margin-bottom:10px}.sample-image img{display:block;width:100%;border-radius:8px}.sample-image svg{position:absolute;inset:0;width:100%;height:100%}.sample small{display:block;color:#60799b;margin:5px 0}.sample p{font-size:14px;color:#60799b}.hidden-file{position:absolute;width:1px;height:1px;opacity:0;pointer-events:none}</style>
