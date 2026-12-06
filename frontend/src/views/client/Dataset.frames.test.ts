import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import Dataset from './Dataset.vue'
import { authenticatedImage, request } from '../../api/request'
import { analysisApi, assetApi } from '../../api'

vi.mock('../../api/request', () => ({ request: vi.fn(), authenticatedImage: vi.fn() }))
vi.mock('../../api', () => ({ assetApi: { list: vi.fn() }, analysisApi: { create: vi.fn(), get: vi.fn() } }))

describe('dataset frame identity', () => {
  let cachedFrame: string
  beforeEach(() => {
    vi.resetAllMocks()
    cachedFrame = 'frame-one'
    URL.revokeObjectURL = vi.fn()
    vi.mocked(authenticatedImage).mockImplementation(async url => 'blob:' + url)
    vi.mocked(request).mockImplementation(async path => {
      if (path === '/datasets/scenes') return [{ token: 'scene', name: 'scene-0103', first_sample_token: 'frame-one' }]
      if (path === '/datasets/scenes/scene/frames') return [{token:'frame-one'}, {token:'frame-two'}]
      if (path.startsWith('/datasets/samples/')) {
        const token = path.split('/').pop()!
        return { token, cameras: [{ token: 'cam-' + token, channel:'CAM_FRONT', url:'/media/' + token }],
          annotations: [{ category: token, translation: [], size: [] }] }
      }
      if (path === '/precomputed/scene-0103/CAM_FRONT/result') return { frame: cachedFrame, camera: 'CAM_FRONT', detectionCounts: { bus: 1 } }
      throw new Error('Unexpected path ' + path)
    })
    vi.mocked(assetApi.list).mockResolvedValue([{ id: 'scene-asset', sceneToken: 'scene' }] as any)
  })

  it('shows original media on later frames and clears the first-frame result', async () => {
    vi.mocked(analysisApi.create).mockResolvedValue({id:'job', modelKey:'yolov8n', status:'COMPLETED', resultJson:'{}'} as any)
    const view = mount(Dataset)
    await flushPromises()
    expect(view.get('.camera-grid img').attributes('src')).toBe('blob:/api/precomputed/scene-0103/CAM_FRONT')
    await view.get('button.primary').trigger('click')
    await flushPromises()
    expect(view.text()).toContain('Front View of Frame 1 · COMPLETED')
    await view.get('input[type=range]').setValue('1')
    await flushPromises()
    expect(view.get('.camera-grid img').attributes('src')).toBe('blob:/media/frame-two')
    expect(view.get('tbody').text()).toContain('frame-two')
    expect(view.get('button.primary').attributes('disabled')).toBeDefined()
    expect(view.text()).not.toContain('Front View of Frame 1 · COMPLETED')
    expect(view.find('.camera-grid .pill').exists()).toBe(false)
    view.unmount()
  })

  it('drops an outdated preview when its recorded sample differs even on frame one', async () => {
    cachedFrame = 'old-frame'
    const view = mount(Dataset)
    await flushPromises()
    expect(view.get('.camera-grid img').attributes('src')).toBe('blob:/media/frame-one')
    expect(view.text()).not.toContain('Objects: 1')
    view.unmount()
  })

  it('discards a delayed analysis response after the user changes frames', async () => {
    let resolveJob!: (value: any) => void
    vi.mocked(analysisApi.create).mockReturnValue(new Promise(resolve => {resolveJob = resolve}))
    const view = mount(Dataset)
    await flushPromises()
    await view.get('button.primary').trigger('click')
    await flushPromises()
    await view.get('input[type=range]').setValue('1')
    resolveJob({id:'old', modelKey:'yolov8n', status:'COMPLETED', resultJson:'{}'})
    await flushPromises()
    expect(view.text()).not.toContain('Front View of Frame 1 · COMPLETED')
    expect(view.get('tbody').text()).toContain('frame-two')
    view.unmount()
  })
})
