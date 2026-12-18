<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { authStore, logout } from '../stores/auth'
import AppIcon from './AppIcon.vue'

interface MenuItem { label: string; path: string; icon: string }
const route = useRoute()
const router = useRouter()
const collapsed = ref(false)
const baseMenuItems = computed<MenuItem[]>(() => {
  switch (authStore.user?.role) {
    case 'ADMIN': return [
      { label: 'System Overview', path: '/admin', icon: '⌂' }, { label: 'Users and Roles', path: '/admin/users', icon: '♙' },
      { label: 'All Images and Videos', path: '/admin/assets', icon: '▣' }, { label: 'All Analysis Jobs', path: '/admin/analysis', icon: '◇' },
      { label: 'Driver View', path: '/admin/role/DRIVER', icon: '◉' }, { label: 'Enterprise View', path: '/admin/role/ENTERPRISE_ADMIN', icon: '▦' },
      { label: 'Researcher View', path: '/admin/role/RESEARCHER', icon: '△' }, { label: 'Reviewer View', path: '/admin/role/REVIEWER', icon: '✓' },
    ]
    case 'DRIVER': return [{ label: 'Driver Overview', path: '/app', icon: '⌂' }, { label: 'Image and Video Detection', path: '/app/analysis', icon: '◉' }]
    case 'ENTERPRISE_ADMIN': return [{ label: 'Enterprise Workspace', path: '/app', icon: '⌂' }, { label: 'Vehicles and Users', path: '/app/vehicles', icon: '▦' }, { label: 'Vehicle Images and Videos', path: '/app/assets', icon: '▣' }, { label: 'Vehicle Analysis Records', path: '/app/analysis', icon: '◇' }]
    case 'RESEARCHER': return [{ label: 'Research Workspace', path: '/app', icon: '⌂' }, { label: 'Experiment Lab', path: '/app/research-lab', icon: '◇' }, { label: 'Test Data', path: '/app/assets', icon: '▣' }, { label: 'Model Analysis Jobs', path: '/app/analysis', icon: '◇' }]
    case 'REVIEWER': return [{ label: 'Review Workspace', path: '/app', icon: '⌂' }, { label: 'Review Queue', path: '/app/review-workbench', icon: '✓' }, { label: 'Organization Content', path: '/app/assets', icon: '▣' }, { label: 'Analysis Records', path: '/app/analysis', icon: '◇' }]
    default: return []
  }
})
const visibleMenuItems = computed<MenuItem[]>(() => {
  const items = [...baseMenuItems.value]
  items.push({label:'Realtime Analysis',path:'/app/realtime',icon:'◉'})
  if(authStore.user?.role==='ADMIN')items.push({label:'LLM Settings',path:'/admin/llm',icon:'◇'})
  if (authStore.user?.role === 'DRIVER' || authStore.user?.role === 'ADMIN') items.push({label:'Vehicles and Binding',path:'/app/vehicles',icon:'▦'})
  items.push({label:'Simulated Scenes',path:'/app/dataset',icon:'▣'}, {label:'Feedback and Notices',path:'/app/reviews',icon:'✓'})
  if (['ADMIN','ENTERPRISE_ADMIN'].includes(authStore.user?.role || '')) items.push({label:'Users and Organization',path:'/app/organization',icon:'♙'})
  return items
})
async function leave(): Promise<void> { try { await logout() } finally { await router.push('/login') } }
</script>

<template>
  <div class="layout-container">
    <aside :class="['sidebar', { collapsed }]">
      <RouterLink class="brand" :to="authStore.user?.role === 'ADMIN' ? '/admin' : '/app'">
        <svg width="33" height="38" viewBox="0 0 34 40" fill="none" aria-hidden="true"><path d="M3 32 17 4l14 28M10 28l7-15 7 15M17 4v33" stroke="#64a8ff" stroke-width="2"/><path d="m13 34 4-9 4 9" fill="#438cff"/></svg>
        <span v-if="!collapsed">DriveScope <em>Live</em><small>See Further. Drive Safer.</small></span>
      </RouterLink>
      <div v-if="!collapsed" class="role-caption">Workspace <span>WORKSPACE</span></div>
      <nav class="side-menu" aria-label="Main navigation">
        <RouterLink v-for="item in visibleMenuItems" :key="item.path" :to="item.path" :title="item.label" :class="{ active: route.path === item.path }">
          <AppIcon :name="item.icon === '⌂' ? 'home' : item.path.includes('vehicles') ? 'car' : item.path.includes('realtime') ? 'play' : item.path.includes('reviews') ? 'shield' : item.path.includes('analysis') ? 'clock' : item.path.includes('users') || item.path.includes('organization') ? 'users' : 'grid'" />
          <span v-if="!collapsed">{{ item.label }}</span>
        </RouterLink>
      </nav>
      <div v-if="!collapsed" class="sidebar-note">Sharper perception<br>Safer every drive<span>SMARTER INSIGHTS. SAFER ROADS.</span></div>
      <button class="collapse-button" type="button" :aria-label="collapsed ? 'Expand menu' : 'Collapse menu'" @click="collapsed = !collapsed">{{ collapsed ? '›' : '‹ Collapse menu' }}</button>
    </aside>
    <div class="layout-body">
      <header class="app-header">
        <div class="header-title"><strong>{{ visibleMenuItems.find(item => item.path === route.path)?.label || 'DriveScope Workspace' }}</strong><small>Advisory road-scene analysis only. DriveScope does not control the vehicle.</small></div>
        <div class="header-actions"><span class="workspace-indicator"><i></i> Workspace</span><RouterLink to="/app/reviews" class="notification-button" aria-label="Feedback and Notices"><AppIcon name="bell" /></RouterLink><div class="account"><div class="avatar">{{ authStore.user?.displayName?.slice(0, 1) }}</div><span>{{ authStore.user?.displayName }}<small>{{ authStore.user?.role === 'DRIVER' ? 'Driver' : authStore.user?.organization || authStore.user?.role }}</small></span><button type="button" title="Sign out" aria-label="Sign out" @click="leave"><AppIcon name="logout" :size="17" /></button></div></div>
      </header>
      <section class="content-shell"><RouterView /></section>
    </div>
  </div>
</template>
