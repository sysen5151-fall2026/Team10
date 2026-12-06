<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { analysisApi } from '../../api'
import { authenticatedImage, request } from '../../api/request'
import type { Job } from '../../types'

type ReviewCase = { id:string; jobId:string; assetName:string; organization:string; reporter:string; feedbackType:string; reason:string; status:string; resolution?:string; researchNote?:string; correctedSummary?:string; correctedRiskLevel?:string; correctedLabels?:string; correctedDirections?:string; createdAt:string }
type Revision = { reviewerId: string | null; recordedAt: string | null; summary: string; riskLevel: string; labels?: string; directions?: string }
const history = ref<Revision[]>([])
const loadedId = ref('')
const loadingEvidence = ref(false)
let evidenceGeneration = 0
let queueGeneration = 0
let mounted = true
const cases=ref<ReviewCase[]>([]), candidates=ref<Job[]>([]), candidateMedia=ref<Record<string,string>>({}), sceneJobs=ref<Job[]>([]), sceneMedia=ref<Record<string,string>>({}), flagReasons=ref<Record<string,string>>({}), selectedId=ref(''), job=ref<Job>(), mediaSrc=ref(''), note=ref(''), statusFilter=ref('ACTIVE'), busy=ref(false), error=ref(''), message=ref(''), correction=ref({summary:'',riskLevel:'UNKNOWN',labels:'',directions:''})
const selected=computed(()=>cases.value.find(c=>c.id===selectedId.value))
const editable = computed(() => !!selected.value && loadedId.value === selected.value.id && selected.value.status !== 'CLOSED' && !busy.value)
const visible=computed(()=>cases.value.filter(c=>statusFilter.value==='ALL'||(statusFilter.value==='ACTIVE'?c.status!=='CLOSED':c.status===statusFilter.value)))
const result=computed<any>(()=>{try{return JSON.parse(job.value?.resultJson||'{}')}catch{return {}}})
const isVideo=computed(()=>/\.(mp4|mov|avi|webm)$/i.test(job.value?.assetName||''))
const counts=computed(()=>result.value.detectionCounts||{})
const risk=computed(()=>result.value.llm?.rawAnswer?.riskAssessment)
async function load() {
 const generation = ++queueGeneration
 const [newCases, newCandidates] = await Promise.all([request<ReviewCase[]>('/reviews'), request<Job[]>('/reviews/candidates')])
 if (!mounted || generation !== queueGeneration) return
 cases.value = newCases
 candidates.value = newCandidates
 clearCandidateMedia()
 if (!newCases.some(c => c.id === selectedId.value)) selectedId.value = newCases.find(c => c.status !== 'CLOSED')?.id || newCases[0]?.id || ''
 await Promise.all([
  loadEvidence(),
  ...newCandidates.map(async candidate => {
   const url = await mediaPreview(candidate.assetId)
   if (mounted && generation === queueGeneration) candidateMedia.value[candidate.id] = url
   else if (url) URL.revokeObjectURL(url)
  }),
 ])
}
async function mediaPreview(assetId: string) {
 try { return await authenticatedImage(`/api/assets/${assetId}/content`) } catch { return '' }
}
function clearMedia(){if(mediaSrc.value)URL.revokeObjectURL(mediaSrc.value);mediaSrc.value=''}
function clearSceneMedia(){Object.values(sceneMedia.value).forEach(url=>URL.revokeObjectURL(url));sceneMedia.value={};sceneJobs.value=[]}
function clearCandidateMedia(){Object.values(candidateMedia.value).forEach(url=>URL.revokeObjectURL(url));candidateMedia.value={}}
async function loadEvidence() {
 const generation = ++evidenceGeneration
 const review = selected.value
 clearMedia()
 clearSceneMedia()
 job.value = undefined
 loadedId.value = ''
 history.value = []
 error.value = ''
 loadingEvidence.value = !!review
 if (!review) return
 note.value = review.resolution || ''
 correction.value = {summary:review.correctedSummary || '', riskLevel:review.correctedRiskLevel || 'UNKNOWN', labels:review.correctedLabels || '', directions:review.correctedDirections || ''}
 const current = () => mounted && generation === evidenceGeneration && selectedId.value === review.id
 try {
  const [evidence, related, revisions] = await Promise.all([
   analysisApi.get(review.jobId),
   request<Job[]>(`/reviews/${review.id}/scene-jobs`),
   request<Revision[]>(`/reviews/${review.id}/corrections`),
  ])
  if (!current()) return
  const [original, ...previews] = await Promise.all([mediaPreview(evidence.assetId), ...related.map(j => mediaPreview(j.assetId))])
  if (!current()) {
   for (const url of [original, ...previews]) if (url) URL.revokeObjectURL(url)
   return
  }
  job.value = evidence
  mediaSrc.value = original
  sceneJobs.value = related
  sceneMedia.value = Object.fromEntries(related.map((j, index) => [j.id, previews[index]]))
  history.value = revisions
  loadedId.value = review.id
 } catch (e) {
  if (current()) error.value = (e as Error).message
 } finally {
  if (current()) loadingEvidence.value = false
 }
}
async function decide(status:string){if(!editable.value||!selected.value||!note.value.trim())return;busy.value=true;error.value='';message.value='';try{await request(`/reviews/${selected.value.id}/decision`,{method:'POST',body:JSON.stringify({status,resolution:note.value})});message.value=`Review saved as ${status}`;await load()}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
async function saveCorrection(){if(!editable.value||!selected.value||!correction.value.summary.trim())return;busy.value=true;error.value='';try{await request(`/reviews/${selected.value.id}/correction`,{method:'PUT',body:JSON.stringify(correction.value)});message.value='Internal corrected annotation saved';await load()}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
function candidateResult(j:Job):any{try{return JSON.parse(j.resultJson||'{}')}catch{return {}}}
async function flagCandidate(j:Job){const reason=flagReasons.value[j.id]?.trim();if(!reason){error.value=`Please describe the problem found in ${j.assetName} before starting review.`;return}busy.value=true;error.value='';try{const created=await request<ReviewCase>('/reviews/reviewer-flag',{method:'POST',body:JSON.stringify({jobId:j.id,reason})});message.value='Analysis marked for review and shared with the Researcher queue';selectedId.value=created.id;await load()}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
function levelClass(level?:string){return `risk-${(level||'UNKNOWN').toLowerCase()}`}
onMounted(()=>load().catch(e=>error.value=e.message));onBeforeUnmount(()=>{mounted=false;clearMedia();clearSceneMedia();clearCandidateMedia()})
</script>

<template><main>
 <div class="page-head"><span class="eyebrow">EVIDENCE REVIEW WORKBENCH</span><h1>Review Queue</h1><p>Inspect the submitted media, model output, directional risk evidence, and reporter statement together before recording a review decision.</p></div>
 <p v-if="error" class="error" role="alert">{{error}}</p><p v-if="message" class="card">{{message}}</p>
 <section class="card candidate-section"><div class="table-head"><div><span class="eyebrow">PROACTIVE REVIEW</span><h2>Organization Analysis Results</h2></div><span>{{candidates.length}} not yet reviewed</span></div><p>These results do not require a Driver report. Inspect any result and open a review case when the output looks incorrect or unsafe.</p><div class="candidate-grid"><article v-for="j in candidates" :key="j.id" class="candidate-card"><div class="table-head"><b>{{j.assetName}}</b><span class="pill">{{j.status}}</span></div><small>{{j.modelKey}} · {{j.modelVersion||'version unavailable'}} · {{new Date(j.createdAt).toLocaleString()}}</small><video v-if="candidateMedia[j.id]&&/\.(mp4|mov|avi|webm)$/i.test(j.assetName)" class="candidate-media" :src="candidateMedia[j.id]" controls></video><img v-else-if="candidateMedia[j.id]" class="candidate-media" :src="candidateMedia[j.id]" alt="Original evidence for review"><p v-else class="error">Original media is unavailable or expired; the stored result can still be reviewed.</p><p v-if="j.errorMessage" class="error">{{j.errorMessage}}</p><template v-if="j.resultJson"><p><b v-if="candidateResult(j).llm?.rawAnswer">Unverified model claim · </b>{{candidateResult(j).llm?.rawAnswer?.summary||candidateResult(j).notice||'Structured detection result available.'}}</p><div class="actions"><span v-for="(n,label) in candidateResult(j).detectionCounts" class="pill">{{label}}: {{n}}</span></div><p v-if="candidateResult(j).llm?.rawAnswer?.riskAssessment"><b>Risk:</b> {{candidateResult(j).llm.rawAnswer.riskAssessment.overallLevel}} — {{candidateResult(j).llm.rawAnswer.riskAssessment.overallReason}}</p><details><summary>Inspect full result</summary><pre>{{JSON.stringify(candidateResult(j),null,2)}}</pre></details></template><label><b>Problem found (required)</b><textarea v-model="flagReasons[j.id]" maxlength="2000" placeholder="Example: A truck is visible at the rear, but the model returned no detection."></textarea></label><button class="primary" :disabled="busy" @click="flagCandidate(j)">Mark as Problem and Start Review</button></article><p v-if="!candidates.length" class="empty">All available organization results already have a review case, or no completed analysis exists yet.</p></div></section>
 <section class="review-layout">
  <aside class="card review-queue"><div class="table-head"><h2>Cases</h2><span>{{visible.length}} shown</span></div><select v-model="statusFilter"><option value="ACTIVE">Active</option><option value="OPEN">Open</option><option value="IN_REVIEW">In review</option><option value="CONFIRMED">Confirmed</option><option value="DISMISSED">Dismissed</option><option value="INSUFFICIENT_EVIDENCE">Insufficient evidence</option><option value="CLOSED">Closed</option><option value="ALL">All</option></select>
   <button v-for="c in visible" :key="c.id" type="button" :disabled="busy" :class="['case-button',{selected:c.id===selectedId}]" @click="selectedId=c.id;loadEvidence()"><span><b>{{c.assetName}}</b><small>{{c.reporter}} · {{new Date(c.createdAt).toLocaleString()}}</small></span><i>{{c.status}}</i><em>{{c.feedbackType}} · {{c.reason}}</em></button>
   <p v-if="!visible.length" class="empty">No cases in this queue.</p>
  </aside>
  <section v-if="selected&&job&&loadedId===selected.id" class="review-detail">
   <article class="card"><div class="table-head"><div><span class="eyebrow">SOURCE EVIDENCE</span><h2>{{selected.assetName}}</h2></div><span class="pill">{{selected.status}}</span></div><p><span class="pill">{{selected.feedbackType}}</span> <b>Review reason:</b> {{selected.reason}}</p><video v-if="mediaSrc&&isVideo" class="evidence-media" :src="mediaSrc" controls></video><img v-else-if="mediaSrc" class="evidence-media" :src="mediaSrc" alt="Media submitted for review"><p v-else>Original media unavailable.</p><p>{{selected.organization}} · model {{job.modelKey}} <span v-if="job.modelVersion">({{job.modelVersion}})</span> · job {{job.status}}</p></article>
   <article class="card"><div class="table-head"><div><span class="eyebrow">SCENE-LEVEL EVIDENCE</span><h2>All Related Views and Runs</h2></div><span>{{sceneJobs.length}} items</span></div><p>These runs share the selected asset or its recorded dataset scene within this organization.</p><div class="scene-review-grid"><figure v-for="view in sceneJobs" :key="view.id"><img v-if="sceneMedia[view.id]" :src="sceneMedia[view.id]" :alt="view.assetName"><figcaption><b>{{view.assetName}}</b><span>{{view.modelKey}} · {{view.status}}</span></figcaption></figure></div></article>
   <article class="card"><h2>Model Evidence</h2><p v-if="job.errorMessage" class="error">{{job.errorMessage}}</p><div class="actions"><span v-for="(n,label) in counts" :key="label" class="pill">{{label}}: {{n}}</span><span v-if="!Object.keys(counts).length" class="pill">No object counts</span></div><template v-if="result.llm?.rawAnswer"><p><b>UNVERIFIED model claim · </b>{{result.llm.rawAnswer.summary}}</p><div v-if="risk" class="risk-review-grid"><div v-for="side in ['left','front','right','rear']" :key="side"><strong :class="levelClass(risk.directions?.[side]?.level)">{{side}} · {{risk.directions?.[side]?.level||'UNKNOWN'}}</strong><ul><li v-for="reason in risk.directions?.[side]?.reasons">{{reason}}</li></ul></div></div><h3>Cut-in observations</h3><ul><li v-for="item in result.llm.rawAnswer.cutInConcerns">{{item}}</li></ul></template><details><summary>Open complete structured output</summary><pre>{{JSON.stringify(result,null,2)}}</pre></details></article>
   <form class="card correction-panel" @submit.prevent="saveCorrection"><div class="table-head"><div><span class="eyebrow">INTERNAL · NOT VISIBLE TO DRIVER</span><h2>Correct Model Annotation</h2></div><span class="pill">Reviewer annotation</span></div><fieldset :disabled="!editable"><label>Correct scene summary<textarea required maxlength="2000" v-model="correction.summary" placeholder="Write what the reviewed scene actually contains."></textarea></label><div class="correction-grid"><label>Correct risk level<select v-model="correction.riskLevel"><option>LOW</option><option>MEDIUM</option><option>HIGH</option><option>UNKNOWN</option></select></label><label>Correct object labels<input maxlength="1000" v-model="correction.labels" placeholder="car × 3, pedestrian × 1"></label></div><label>Correct directional situation<textarea maxlength="1000" v-model="correction.directions" placeholder="Left: ... Front: ... Right: ... Rear: ..."></textarea></label><button class="primary" :disabled="busy||!correction.summary.trim()">Save Internal Correction</button></fieldset></form>
   <details v-if="history.length" class="card"><summary>Correction history ({{history.length}})</summary>
    <ol><li v-for="(revision,index) in history" :key="index"><strong>Revision {{index+1}} · {{revision.riskLevel}}</strong>
     <p>{{revision.summary}}</p><p v-if="revision.labels">Evidence / labels: {{revision.labels}}</p><p v-if="revision.directions">Directions / follow-up: {{revision.directions}}</p>
     <small v-if="revision.recordedAt">Reviewer {{revision.reviewerId}} · {{new Date(revision.recordedAt).toLocaleString()}}</small><small v-else>Existing correction; author and time were not recorded.</small>
    </li></ol></details>
   <article class="card decision-panel"><h2>Review Decision</h2><p>This decision, correction, and research note are internal. The driver only sees the feedback category and processing status.</p><textarea :disabled="!editable" v-model="note" maxlength="255" placeholder="Example: The front-right vehicle crosses the lane marking; model missed the cut-in cue."></textarea><div class="actions"><button :disabled="!editable||!note.trim()" @click="decide('IN_REVIEW')">Save In Review</button><button class="primary" :disabled="!editable||!note.trim()" @click="decide('CONFIRMED')">Confirm Issue</button><button :disabled="!editable||!note.trim()" @click="decide('DISMISSED')">Dismiss Issue</button><button :disabled="!editable||!note.trim()" @click="decide('INSUFFICIENT_EVIDENCE')">Insufficient Evidence</button><button v-if="['CONFIRMED','DISMISSED','INSUFFICIENT_EVIDENCE'].includes(selected.status)" :disabled="!editable||!note.trim()" @click="decide('CLOSED')">Close Case</button></div><p v-if="selected.researchNote"><b>Research follow-up:</b> {{selected.researchNote}}</p></article>
  </section><section v-else class="card empty">{{loadingEvidence ? 'Loading case evidence…' : selected ? 'Case evidence is unavailable.' : 'Select a review case to inspect its evidence.'}}</section>
 </section>
</main></template>
