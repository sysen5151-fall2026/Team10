import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import type { Job } from '../../types'
import { analysisApi } from '../../api'
import { authenticatedImage, request } from '../../api/request'
import ReviewWorkbench from './ReviewWorkbench.vue'

vi.mock('../../api', () => ({analysisApi: {get: vi.fn()}}))
vi.mock('../../api/request', () => ({authenticatedImage: vi.fn(), request: vi.fn()}))

it('discards a late case preview before allowing a correction on another case', async () => {
  vi.stubGlobal('URL', {revokeObjectURL: vi.fn()})
  const cases = ['a','b'].map(id => ({id, jobId: id, assetName: id + '.jpg', status: 'OPEN'}))
  vi.mocked(request).mockImplementation(async path => path === '/reviews' ? cases : [])
  vi.mocked(analysisApi.get).mockImplementation(async id => ({id, assetId:id} as Job))
  let resolveOld!: (url: string) => void
  vi.mocked(authenticatedImage).mockImplementation(async path => {
    if (path === '/api/assets/a/content') return new Promise<string>(resolve => {resolveOld=resolve})
    return 'blob:b'
  })
  const wrapper = mount(ReviewWorkbench)
  try {
    await vi.waitFor(() => expect(authenticatedImage).toHaveBeenCalledWith('/api/assets/a/content'))
    expect(wrapper.find('.correction-panel').exists()).toBe(false)
    await wrapper.findAll('.case-button')[1].trigger('click')
    await flushPromises()
    expect(wrapper.get('.evidence-media').attributes('src')).toBe('blob:b')
    resolveOld('blob:a')
    await flushPromises()
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:a')
    expect(wrapper.get('.evidence-media').attributes('src')).toBe('blob:b')
    await wrapper.get('.correction-panel textarea').setValue('Checked B')
    await wrapper.get('form').trigger('submit')
    expect(request).toHaveBeenCalledWith('/reviews/b/correction', expect.objectContaining({
      method: 'PUT', body: expect.stringContaining('Checked B'),
    }))
  } finally {
    wrapper.unmount()
    vi.unstubAllGlobals()
  }
})
