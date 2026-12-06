import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import RealtimeFast from './RealtimeFast.vue'
import { analysisApi, assetApi, realtimeApi, vehicleApi } from '../../api'

vi.mock('../../api', () => ({ assetApi: { upload: vi.fn() }, analysisApi: {create:vi.fn(), get:vi.fn()},
  realtimeApi: { frame:vi.fn() }, vehicleApi: {list:vi.fn()} }))
vi.mock('../../stores/auth', () => ({authStore:{user:{role:'REVIEWER'}}}))

async function setup() {
  const view = mount(RealtimeFast)
  await flushPromises()
  const video = view.get('video').element
  Object.defineProperties(video, { readyState:{value:4}, videoWidth:{value:640}, videoHeight:{value:360},
    ended:{value:false, writable:true} })
  const file = view.get('input[type=file]')
  Object.defineProperty(file.element, 'files', {value:[new File(['video'], 'test.mp4')]})
  await file.trigger('change')
  await view.get('[name=capturedAt]').setValue('2026-12-06T12:00:00Z')
  await view.get('[name=sourceId]').setValue('camera-1')
  await view.get('input[type=number]').setValue('.1')
  return { view, video }
}

describe('realtime processing status', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    URL.createObjectURL = vi.fn(() => 'blob:test')
    URL.revokeObjectURL = vi.fn()
    vi.spyOn(HTMLMediaElement.prototype,'play').mockResolvedValue(undefined)
    vi.spyOn(HTMLMediaElement.prototype,'pause').mockImplementation(() => {})
    vi.spyOn(HTMLCanvasElement.prototype,'getContext').mockReturnValue({drawImage:vi.fn()} as any)
    vi.spyOn(HTMLCanvasElement.prototype,'toBlob').mockImplementation(cb => cb(new Blob(['frame'],{type:'image/jpeg'})))
    vi.mocked(vehicleApi.list).mockResolvedValue([])
    vi.mocked(assetApi.upload).mockResolvedValue({ id: 'asset' } as any)
  })
  afterEach(() => {vi.restoreAllMocks()})

  it('surfaces a permanent configuration failure without repeatedly uploading', async () => {
    vi.mocked(realtimeApi.frame).mockRejectedValue(new Error('No published detector'))
    const {view} = await setup()
    await view.get('button.primary').trigger('click')
    await flushPromises()
    expect(view.get('[role=alert]').text()).toBe('No published detector')
    expect(view.text()).toContain('Analysis stopped · 0 frame(s) analyzed')
    expect(realtimeApi.frame).toHaveBeenCalledTimes(1)
    view.unmount()
  })

  it('reports zero results when playback ends while the worker is busy', async () => {
    const {view,video} = await setup()
    vi.mocked(realtimeApi.frame).mockImplementation(async () => {
      Object.defineProperty(video,'ended',{value:true})
      throw new Error('Worker busy; retry later')
    })
    await view.get('button.primary').trigger('click')
    await vi.waitFor(() => expect(view.get('[role=alert]').text()).toContain('No frames were analyzed'))
    expect(view.text()).not.toContain('Playback ended')
    view.unmount()
  })

  it('reports a lane failure separately and still runs the independent vision analysis', async () => {
    const {view,video} = await setup()
    vi.mocked(realtimeApi.frame).mockImplementation(async () => {
      Object.defineProperty(video,'ended',{value:true})
      return {detections:[]}
    })
    vi.mocked(analysisApi.create).mockRejectedValueOnce(new Error('Lane model unavailable'))
      .mockResolvedValueOnce({status:'COMPLETED', resultJson:'{"llm":{"status":"COMPLETED"}}'} as any)
    await view.get('button.primary').trigger('click')
    await vi.waitFor(() => expect(view.text()).toContain('Playback ended · 1 frame(s) analyzed'))
    expect(view.text()).toContain('CLRNet · FAILED')
    expect(view.text()).toContain('Lane model unavailable')
    expect(view.text()).toContain('Vision LLM · COMPLETED')
    view.unmount()
  })
})
