<script setup lang="ts">
import {onMounted,ref} from 'vue'
import {adminApi} from '../../api'
import {request} from '../../api/request'
import type {User} from '../../types'
import {authStore} from '../../stores/auth'
import InstallationRetirement from './InstallationRetirement.vue'
const users=ref<User[]>([]),error=ref(''),busy=ref(false)
const form=ref({username:'',password:'',displayName:'',role:'DRIVER',organization:''})
async function load(){users.value=await adminApi.users()}
async function deactivate(user: User) {
  if (!window.confirm(`Deactivate ${user.username} and revoke all their sessions?`)) return
  busy.value = true
  error.value = ''
  try {
    const updated = await adminApi.deactivateUser(user.id)
    users.value = users.value.map(account => account.id === user.id ? updated : account)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function create(){busy.value=true;error.value='';try{await request('/admin/users',{method:'POST',body:JSON.stringify({...form.value,organization:form.value.organization||null})});form.value={username:'',password:'',displayName:'',role:'DRIVER',organization:''};await load()}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
onMounted(()=>load().catch(e=>error.value=e.message))
</script>
<template><main><div class="page-head"><span class="eyebrow">USER & ORGANIZATION MANAGEMENT</span><h1>Users and Roles</h1><p>Platform admins create accounts and organizations. Internal enterprise members are managed by Enterprise Admins in the enterprise workspace.</p></div><p v-if="error" class="error">{{error}}</p><form class="card form-row" @submit.prevent="create"><label>Username<input required v-model="form.username"></label><label>Name<input required v-model="form.displayName"></label><label>Password<input required minlength="8" type="password" v-model="form.password"></label><label>Role<select v-model="form.role"><option>DRIVER</option><option>ENTERPRISE_ADMIN</option><option>RESEARCHER</option><option>REVIEWER</option><option>ADMIN</option></select></label><label>Organization Name<input v-model="form.organization" :required="['ENTERPRISE_ADMIN','RESEARCHER','REVIEWER'].includes(form.role)"></label><button class="primary" :disabled="busy">Create Account</button></form><section class="card"><h2>Account List · {{users.length}}</h2><div class="scroll-table"><table><thead><tr><th>Name</th><th>Account</th><th>Role</th><th>Organization</th><th>Status</th><th>Action</th></tr></thead><tbody><tr v-for="u in users" :key="u.id"><td>{{u.displayName}}</td><td>{{u.username}}</td><td>{{u.role}}</td><td>{{u.organization||'Personal / Platform'}}</td>
<td>{{u.enabled ? 'Active' : 'Deactivated'}}</td>
<td><button v-if="u.enabled && u.id !== authStore.user?.id" :disabled="busy" @click="deactivate(u)">Deactivate</button></td></tr></tbody></table></div></section><InstallationRetirement /></main></template>
