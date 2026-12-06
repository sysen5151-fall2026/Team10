<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { request, authenticatedImage } from '../../api/request'
import { analysisApi, assetApi } from '../../api'
import type { Job } from '../../types'

type Scene = { name: string; token: string; first_sample_token: string; nbr_samples: number }
type Camera = { token: string; channel: string; url: string }
type Picture = Camera & { src: string; preparedResult?: any }
type Sample = { token: string; cameras: Camera[]; annotations: any[] }

const scenes = ref<Scene[]>([]), scene = ref(''), frames = ref<{token: string}[]>([]), frame = ref(0)
const sample = ref<Sample>(), pictures = ref<Picture[]>([]), error = ref(''), busy = ref(false), job = ref<Job>()
const currentScene = computed(() => scenes.value.find(item => item.token === scene.value))
const frameToken = computed(() => frames.value[frame.value]?.token)
const firstFrame = computed(() => !!frameToken.value && frameToken.value === currentScene.value?.first_sample_token)
const jobResult = computed<any>(() => { try { return JSON.parse(job.value?.resultJson || '{}') } catch { return {} } })
let sceneRevision = 0, frameRevision = 0, alive = true

function selectScene103() {
  const preset = scenes.value.find(item => item.name === 'scene-0103')
  if (preset) { scene.value = preset.token; frame.value = 0 }
}

function release(images: Picture[]) {
  images.forEach(image => URL.revokeObjectURL(image.src))
}

async function loadPicture(camera: Camera, sceneName: string, token: string, usePreview: boolean): Promise<Picture> {
  if (usePreview) {
    const path = '/precomputed/' + sceneName + '/' + camera.channel
    try {
      const result = await request<any>(path + '/result')
      if (result.frame === token && result.camera === camera.channel) {
        return { ...camera, preparedResult: result, src: await authenticatedImage('/api' + path) }
      }
    } catch { /* Precomputed previews are optional. Use the selected camera's original below. */ }
  }
  return { ...camera, src: await authenticatedImage(camera.url) }
}

async function loadFrame() {
  const revision = ++frameRevision
  const token = frameToken.value, selectedScene = currentScene.value, usePreview = firstFrame.value
  release(pictures.value)
  pictures.value = []
  sample.value = undefined
  job.value = undefined
  busy.value = false
  error.value = ''
  if (!token || !selectedScene) return
  const loaded: Picture[] = []
  try {
    const selected = await request<Sample>('/datasets/samples/' + token)
    if (revision !== frameRevision) return
    const results = await Promise.allSettled(selected.cameras.map(camera => loadPicture(camera, selectedScene.name, token, usePreview)))
    for (const result of results) if (result.status === 'fulfilled') loaded.push(result.value)
    const failure = results.find(result => result.status === 'rejected')
    if (revision !== frameRevision) { release(loaded); return }
    if (failure?.status === 'rejected') throw failure.reason
    sample.value = selected
    pictures.value = loaded
  } catch (e) {
    release(loaded)
    if (revision === frameRevision) error.value = (e as Error).message
  }
}

async function loadScene() {
  const revision = ++sceneRevision
  frames.value = []
  frame.value = 0
  error.value = ''
  if (!scene.value) return
  try {
    const data = await request<{token: string}[]>('/datasets/scenes/' + scene.value + '/frames')
    if (revision === sceneRevision) frames.value = data
  } catch (e) { if (revision === sceneRevision) error.value = (e as Error).message }
}

async function analyze(model: string) {
  if (!sample.value || busy.value || (model === 'yolov8n' && !firstFrame.value)) return
  const revision = frameRevision, selectedScene = scene.value
  busy.value = true
  error.value = ''
  job.value = undefined
  try {
    const asset = (await assetApi.list()).find(item => item.sceneToken === selectedScene)
    if (revision !== frameRevision) return
    if (!asset) throw new Error('This dataset scene has not been imported')
    let current = await analysisApi.create(asset.id, model)
    while (revision === frameRevision) {
      job.value = current
      if (current.status === 'COMPLETED' || current.status === 'FAILED') break
      await new Promise(resolve => setTimeout(resolve, 1000))
      if (revision !== frameRevision) return
      current = await analysisApi.get(current.id)
    }
  } catch (e) { if (revision === frameRevision) error.value = (e as Error).message }
  finally { if (revision === frameRevision) busy.value = false }
}

watch(scene, loadScene, {flush: 'sync'})
watch(frameToken, loadFrame, {flush: 'sync'})
onMounted(async () => {
  try {
    const available = await request<Scene[]>('/datasets/scenes')
    if (alive) { scenes.value = available; scene.value = available[0]?.token || '' }
  } catch (e) { if (alive) error.value = (e as Error).message }
})
onBeforeUnmount(() => { alive = false; sceneRevision++; frameRevision++; release(pictures.value) })
</script>
<template><main><div class="page-head"><span class="eyebrow">MULTI-VIEW SIMULATION DATA</span><h1>Simulated Scene Browser</h1><p>Browse synchronized camera views and reference annotations.</p></div><p v-if="error" class="error" role="alert">{{error}}</p><section class="card form-row"><label>Scene<select v-model="scene"><option v-for="s in scenes" :value="s.token">{{s.name}} · {{s.nbr_samples}} frames</option></select></label><button type="button" @click="selectScene103">Load scene 103 preset</button><label>Frame {{frameToken ? frame+1 : 0}} / {{frames.length}}<input v-model.number="frame" type="range" min="0" :max="Math.max(0,frames.length-1)"></label><button :disabled="busy || !sample" @click="analyze('dataset-ground-truth')">Whole-Scene Reference Statistics</button><button class="primary" :disabled="busy || !sample || !firstFrame" @click="analyze('yolov8n')">Detect Front View of Frame 1</button></section><section class="camera-grid"><article v-for="pic in pictures" :key="pic.token" class="card"><h3>{{pic.channel}}</h3><img :src="pic.src" :alt="pic.channel + (pic.preparedResult ? ' detection preview' : ' original camera image')"><template v-if="pic.preparedResult"><div class="actions"><span class="pill">Objects: {{Object.values(pic.preparedResult.detectionCounts||{}).reduce((a:any,b:any)=>a+Number(b),0)}}</span><span class="pill">Lane model: {{(pic.preparedResult.laneModelComparison||[]).find((m:any)=>m.model?.startsWith('CLRNet'))?.status||'NOT_AVAILABLE'}}</span><span class="pill">Road area: {{pic.preparedResult.roadGeometry?.status||'NOT_ASSESSED'}}</span></div><p v-if="(pic.preparedResult.laneModelComparison||[]).find((m:any)=>m.model?.startsWith('CLRNet'))"><b>CLRNet:</b> {{(pic.preparedResult.laneModelComparison||[]).find((m:any)=>m.model?.startsWith('CLRNet')).reason}} · Lane count: {{(pic.preparedResult.laneModelComparison||[]).find((m:any)=>m.model?.startsWith('CLRNet')).laneCount||0}}</p><p v-if="pic.preparedResult.llm">LLM verification · {{pic.preparedResult.llm.verificationStatus||pic.preparedResult.llm.status}}</p></template></article></section><section v-if="sample" class="card"><h2>Current Scene Frame · {{sample.annotations.length}} reference objects</h2><div class="scroll-table"><table><thead><tr><th>Category</th><th>Position</th><th>Size</th><th>Sensor Points</th></tr></thead><tbody><tr v-for="a in sample.annotations"><td>{{a.category}}</td><td>{{a.translation.map((n:number)=>n.toFixed(2)).join(', ')}}</td><td>{{a.size.map((n:number)=>n.toFixed(2)).join(', ')}}</td><td>{{a.num_lidar_pts}}</td></tr></tbody></table></div></section><section v-if="job" class="card"><h2>{{job.modelKey === 'dataset-ground-truth' ? 'Whole-Scene Reference Statistics' : 'Front View of Frame 1'}} · {{job.status}}</h2><p v-if="job.errorMessage" role="alert">{{job.errorMessage}}</p><div v-if="jobResult.detectionCounts" class="actions"><span v-for="(n,label) in jobResult.detectionCounts" class="pill">{{label}}: {{n}}</span></div><p v-if="jobResult.roadGeometry"><b>Lane area:</b> {{jobResult.roadGeometry.status}} · {{jobResult.roadGeometry.reason}}</p><ul v-if="jobResult.warnings"><li v-for="warning in jobResult.warnings"><b>{{warning.level}}</b> · {{warning.message}}</li></ul><details><summary>Structured final output</summary><pre>{{JSON.stringify(jobResult,null,2)}}</pre></details></section></main></template>
