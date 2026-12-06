<script setup lang="ts">
import { computed, ref } from 'vue'
import { request } from '../../api/request'

interface Evidence { id: string; name: string; disposition: string }
interface Task { id: string; kind: string; status: string; needsTransfer: boolean }
interface Inventory { evidence: Evidence[]; tasks: Task[]; blockers: string[]; accounts: string[]; sessions: number; providerCredentials: string[] }
const inventory = ref<Inventory>()
const busy = ref(false)
const error = ref('')
const custodian = ref('')
const reason = ref('')
const transferTaskIds = ref<string[]>([])
const providerDecisions = ref<Record<string, {action: string; reference: string}>>({})
const providersReady = computed(() => (inventory.value?.providerCredentials || []).every(id => {
  const decision = providerDecisions.value[id]
  return decision?.action && decision.reference.trim().length > 0 && decision.reference.length <= 255
    && Array.from(decision.reference).every(c => c.charCodeAt(0) >= 32 && !(c.charCodeAt(0) >= 127 && c.charCodeAt(0) <= 159))
}))
const receipt = ref<{ decisionId: string }>()
const tasks = computed(() => inventory.value?.tasks.filter(t => t.needsTransfer) || [])

async function run(action: () => Promise<void>) {
  busy.value = true
  error.value = ''
  try { await action() } catch (e) { error.value = (e as Error).message }
  finally { busy.value = false }
}
async function refresh() {
  inventory.value = await request<Inventory>('/admin/retirement')
  providerDecisions.value = Object.fromEntries(inventory.value.providerCredentials.map(id => [id, providerDecisions.value[id] || { action: '', reference: '' }]))
  transferTaskIds.value = transferTaskIds.value.filter(id => tasks.value.some(task => task.id === id))
}
async function dispose(asset: Evidence, action: 'ARCHIVE' | 'DELETE') {
  if (action === 'DELETE' && !window.confirm(`Permanently delete the governed evidence for ${asset.name}?`)) return
  await run(async () => {
    await request(`/assets/${asset.id}/disposition/${action}`, { method: 'POST', body: JSON.stringify({ reason: reason.value }) })
    await refresh()
  })
}
async function complete() {
  if (!window.confirm('Retire this entire installation? All user accounts, sessions and worker credentials will lose access.')) return
  await run(async () => {
    receipt.value = await request('/admin/retirement/complete', {
      method: 'POST', body: JSON.stringify({ custodian: custodian.value, reason: reason.value, transferTaskIds: transferTaskIds.value, providerDecisions: providerDecisions.value })
    })
  })
}
</script>

<template>
  <section class="card">
    <h2>Installation retirement</h2>
    <p v-if="receipt" role="status">
      Installation retired. Decision {{ receipt.decisionId }}. The closure receipt is in the installation storage directory as retirement-receipt.json.
    </p>
    <template v-else>
      <button :disabled="busy" @click="run(refresh)">{{ inventory ? 'Refresh inventory' : 'Inspect retirement inventory' }}</button>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <template v-if="inventory">
        <p>{{ inventory.accounts.length }} user accounts and {{ inventory.sessions }} sessions in scope. Closure also revokes the worker credential.</p>
        <label>Authorized retirement decision <input v-model="reason" maxlength="500" required></label>
        <label>Receiving custodian <input v-model="custodian" maxlength="255" required></label>
        <ul v-if="inventory.blockers.length"><li v-for="item in inventory.blockers" :key="item">{{ item }}</li></ul>
        <table v-if="inventory.evidence.length">
          <thead><tr><th>Evidence</th><th>Disposition</th><th>Action</th></tr></thead>
          <tbody><tr v-for="asset in inventory.evidence" :key="asset.id">
            <td>{{ asset.name }}</td><td>{{ asset.disposition }}</td>
            <td v-if="asset.disposition === 'RETAINED'">
              <button :disabled="busy || !reason.trim()" @click="dispose(asset, 'ARCHIVE')">Archive</button>
              <button :disabled="busy || !reason.trim()" @click="dispose(asset, 'DELETE')">Delete</button>
            </td><td v-else></td>
          </tr></tbody>
        </table>
        <fieldset v-if="inventory.providerCredentials.length"><legend>External provider credentials</legend>
          <div v-for="id in inventory.providerCredentials" :key="id">
            <label>{{ id }}
              <select v-model="providerDecisions[id].action"><option value="">Select disposition</option><option value="ISSUER_REVOKED">Revoked by issuer</option><option value="TRANSFERRED">Transferred to the receiving custodian</option></select>
            </label>
            <label>Issuer or handover reference <input v-model="providerDecisions[id].reference" maxlength="255" required></label>
          </div>
        </fieldset>
        <fieldset v-if="tasks.length"><legend>Tasks to transfer to the receiving custodian</legend>
          <label v-for="task in tasks" :key="task.id">
            <input v-model="transferTaskIds" type="checkbox" :value="task.id">{{ task.kind }} {{ task.id }} ({{ task.status }})
          </label>
        </fieldset>
        <button :disabled="busy || !!inventory.blockers.length || !reason.trim() || !custodian.trim() || !providersReady || transferTaskIds.length !== tasks.length"
                @click="complete">Retire installation</button>
      </template>
    </template>
  </section>
</template>
