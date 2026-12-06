<script setup lang="ts">
import CaptureFields from '../../components/CaptureFields.vue'
import { emptyCapture } from '../../captureMetadata'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { analysisApi, assetApi } from '../../api'
import type { Asset, Job } from '../../types'

const capture = ref(emptyCapture())
const assets=ref<Asset[]>([]), selectedAsset=ref(''), file=ref<File>(), input=ref<HTMLInputElement>(), selectedModels=ref(['yolov8n','yolo-llm-gemma3','yolo-llm-qwen25vl']), runs=ref<Job[]>([]), busy=ref(false), error=ref(''), experimentName=ref('Baseline comparison'), alive=ref(true)
const asset=computed(()=>assets.value.find(a=>a.id===selectedAsset.value))
const published=ref<string[]>([])
const algorithms=computed(()=>[
 {key:'yolov8n',name:'YOLOv8n Detection',description:'Object boxes, labels, confidence, and counts.',allowed:true},
 {key:'clrnet-yolov8n',name:'CLRNet DLA34 Lane Detection',description:'Official CLRNet CULane checkpoint on the same image; reports lane count and lane evidence.',allowed:true},
 {key:'yolo-llm-gemma3',name:'YOLO + Gemma 3 4B',description:'YOLO detections plus Gemma 3 local scene and risk interpretation.',allowed:true},
 {key:'yolo-llm-qwen25vl',name:'YOLO + Qwen2.5-VL 3B',description:'YOLO detections plus Qwen2.5-VL local scene and risk interpretation.',allowed:true},
 {key:'ms2-yolov8n',name:'MS2 YOLOv8n',description:'Parallel perception and tracking.',allowed:true},
 {key:'yolo-llm',name:'YOLO + Vision LLM',description:'Local vision-language interpretation.',allowed:true},
 {key:'dataset-ground-truth',name:'Simulated Scene Reference',description:'Reference label statistics for a synchronized simulated scene.',allowed:false},
].map(a=>({...a,allowed:a.allowed&&published.value.includes(a.key)})))
function parsed(j:Job):any{try{return JSON.parse(j.resultJson||'{}')}catch{return {}}}
function metric(j:Job){const r=parsed(j),counts=Object.values(r.detectionCounts||{}) as number[];return {objects:counts.reduce((a,b)=>a+b,0),frames:r.processedFrames??'—',seconds:r.elapsedSeconds??(j.completedAt&&j.createdAt?((+new Date(j.completedAt)-+new Date(j.createdAt))/1000).toFixed(1):'—'),llm:r.llm?.verificationStatus||(r.llm?.answer?'UNVERIFIED':r.llm?.status)||'—'}}
const lookup=ref(''),snapshot=ref<Record<string,unknown>>()
async function inspect(replay:boolean){busy.value=true;error.value='';try{
  if(replay){const job=await analysisApi.replay(lookup.value.trim());runs.value.push(job);lookup.value=job.id;await wait(job)}
  snapshot.value=await analysisApi.snapshot(lookup.value.trim())
}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
async function load(){[assets.value,published.value]=await Promise.all([assetApi.list(),analysisApi.publishedPipelines()]);selectedModels.value=published.value.slice(0,3);selectedAsset.value ||= assets.value[0]?.id||''}
function toggle(key:string,checked:boolean){selectedModels.value=checked?[...new Set([...selectedModels.value,key])]:selectedModels.value.filter(x=>x!==key)}
async function wait(initial:Job){let current=initial;while(alive.value&&!['COMPLETED','FAILED'].includes(current.status)){await new Promise(r=>setTimeout(r,800));try{current=await analysisApi.get(current.id,AbortSignal.timeout(30000))}catch(e){throw new Error(`Could not refresh job ${current.id}: ${(e as Error).message}. Read its snapshot to check again.`)};runs.value=runs.value.map(j=>j.id===current.id?current:j)}return current}
async function run(){busy.value=true;error.value='';runs.value=[];try{let id=selectedAsset.value;if(file.value){const uploaded=await assetApi.upload(file.value,capture.value);id=uploaded.id;assets.value.unshift(uploaded);selectedAsset.value=id}if(!id)throw new Error('Choose test data first');const enabled=selectedModels.value.filter(key=>algorithms.value.some(a=>a.key===key&&a.allowed));if(!enabled.length)throw new Error('Select at least one compatible pipeline');for(const key of enabled){if(!alive.value)return;const created=await analysisApi.experiment(id,key);runs.value.push(created);lookup.value=created.id;await wait(created)}}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
function choose(e:Event){capture.value=emptyCapture();file.value=(e.target as HTMLInputElement).files?.[0]}
onMounted(()=>load().catch(e=>error.value=e.message));onBeforeUnmount(()=>alive.value=false)
</script>

<template><main><div class="page-head"><span class="eyebrow">REPRODUCIBLE MODEL TESTING</span><h1>Experiment Lab</h1><p>Run registered analysis pipelines against the same image, video, or simulated scene and compare their outputs side by side.</p></div><p v-if="error" class="error" role="alert">{{error}}</p>
 <section class="card experiment-setup"><label>Experiment name<input v-model="experimentName" maxlength="80"></label><label>Existing test data<select v-model="selectedAsset" :disabled="!!file"><option v-for="a in assets" :value="a.id">{{a.originalName}} · {{a.type}}</option></select></label><label>Or upload new test media<input ref="input" class="sr-only-file" type="file" accept="image/*,video/mp4,video/quicktime,video/x-msvideo" @change="choose"><button type="button" class="file-picker" @click="input?.click()">{{file?.name||'Choose image or video'}}</button></label><CaptureFields v-if="file" v-model="capture" :disabled="busy" /><button v-if="file" type="button" @click="file=undefined">Use existing data instead</button>
  <div class="pipeline-picker"><label v-for="a in algorithms" :key="a.key" :class="['pipeline-option',{disabled:!a.allowed}]"><input type="checkbox" :checked="selectedModels.includes(a.key)" :disabled="!a.allowed||busy" @change="toggle(a.key,($event.target as HTMLInputElement).checked)"><span><b>{{a.name}}</b><small>{{a.description}}</small></span></label></div><button class="primary" :disabled="busy||(!file&&!selectedAsset)" @click="run">{{busy?'Experiment running…':'Run Selected Pipelines'}}</button><p>Only server-registered pipelines can run. Arbitrary uploaded source code is intentionally not executed.</p>
 </section>
 <section class="card"><label>Saved experiment ID<input v-model="lookup"></label><button :disabled="busy||!lookup" @click="inspect(false)">Read snapshot</button><button :disabled="busy||!lookup" @click="inspect(true)">Replay experiment</button><pre v-if="snapshot">{{JSON.stringify(snapshot,null,2)}}</pre></section>
 <section v-if="runs.length" class="card"><div class="table-head"><div><span class="eyebrow">COMPARISON</span><h2>{{experimentName}}</h2></div><span>{{runs.length}} pipeline runs</span></div><div class="scroll-table"><table><thead><tr><th>Pipeline</th><th>Status / version</th><th>Objects</th><th>Frames</th><th>Runtime</th><th>LLM</th></tr></thead><tbody><tr v-for="j in runs" :key="j.id"><td><b>{{j.modelKey}}</b><small>{{j.assetName}}</small></td><td><span class="pill">{{j.status}}</span><small>{{j.modelVersion||'pending'}}</small></td><td>{{metric(j).objects}}</td><td>{{metric(j).frames}}</td><td>{{metric(j).seconds}} s</td><td>{{metric(j).llm}}</td></tr></tbody></table></div></section>
 <section v-if="runs.length" class="experiment-results"><article v-for="j in runs" :key="j.id" class="card"><div class="table-head"><h2>{{j.modelKey}}</h2><span class="pill">{{j.status}}</span></div><p v-if="j.errorMessage" class="error">{{j.errorMessage}}</p><template v-if="j.resultJson"><div class="actions"><span v-for="(n,label) in parsed(j).detectionCounts" class="pill">{{label}}: {{n}}</span></div><p v-if="metric(j).llm==='UNVERIFIED'">Unverified model text is excluded from comparison metrics.</p><details><summary>Structured output</summary><pre>{{JSON.stringify(parsed(j),null,2)}}</pre></details></template></article></section>
</main></template>
