import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import Analysis from './Analysis.vue'
import { analysisApi } from '../../api'
import { authStore } from '../../stores/auth'
import type { Job } from '../../types'

vi.mock('vue-router', () => ({useRoute: () => ({query: {}})}))
vi.mock('../../stores/auth', () => ({authStore: {user: {role: 'DRIVER'}}}))
vi.mock('../../api', () => ({
  analysisApi: {list: vi.fn(), publishedPipelines: async () => ['yolov8n']},
  assetApi: {list: async () => []}, vehicleApi: {list: async () => []},
}))

const roles = ['DRIVER','ENTERPRISE_ADMIN','RESEARCHER','REVIEWER','ADMIN'] as const
const outcomes = ['PENDING','VALID','LOW_CONFIDENCE','INCOMPLETE','UNSUPPORTED','FAILED']
for (const role of roles) {
  for (const outcome of outcomes) {
    it(`${role} reads ${outcome} on the Analysis page`, async () => {
      authStore.user!.role = role
      const status = outcome === 'PENDING' ? 'QUEUED' : outcome === 'FAILED' ? 'FAILED' : 'COMPLETED'
      const result = outcome === 'LOW_CONFIDENCE' ? {llm:{verificationStatus:'UNVERIFIED'}} : {}
      vi.mocked(analysisApi.list).mockResolvedValue([{
        id:'job', assetId:'asset', assetName:'scene.jpg', modelKey:'yolov8n',
        status, analysisOutcome:outcome, requestedBy:'driver', createdAt:'2026-12-06',
        resultJson: status === 'COMPLETED' ? JSON.stringify(result) : undefined,
        errorMessage: status === 'FAILED' ? 'Worker unavailable' : undefined,
      } satisfies Job])
      const view = mount(Analysis)
      try {
        await flushPromises()
        const card = view.get('article')
        expect(card.get('.table-head .pill').text()).toBe(outcome)
        expect(card.text().includes('version unavailable')).toBe(role !== 'DRIVER' && status !== 'QUEUED')
        expect(card.text().includes('Independent review required')).toBe(outcome === 'LOW_CONFIDENCE')
        expect(card.text().includes('Retry Analysis')).toBe(outcome === 'FAILED')
      } finally { view.unmount() }
    })
  }
}
