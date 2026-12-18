import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { analysisApi, realtimeApi } from '../../api'
import type { Job } from '../../types'
import RealtimeFast from './RealtimeFast.vue'

vi.mock('../../stores/auth', () => ({ authStore: { user: { role: 'DRIVER' } } }))
vi.mock('../../api', () => ({
  assetApi: { upload: async () => ({ id: 'sample' }) },
  vehicleApi: { list: async () => [{ id: 'car' }] },
  realtimeApi: { frame: vi.fn() },
  analysisApi: { publishedPipelines: vi.fn(), create: vi.fn(), get: vi.fn() },
}))

const create = vi.mocked(analysisApi.create)
const publications = vi.mocked(analysisApi.publishedPipelines)
const lane = { status: 'AVAILABLE', method: 'clrnet-pth-dla34-v1', lanes: [[[1, 2], [3, 4]]] }
const llm = { status: 'COMPLETED', verificationStatus: 'UNVERIFIED' }
function job(modelKey: string, result: object): Job {
  return {
    id: modelKey + '-job', assetId: 'sample', assetName: 'frame.jpg', modelKey, status: 'COMPLETED',
    resultJson: JSON.stringify(result), requestedBy: 'driver', createdAt: '2026-12-06',
  }
}

let view: VueWrapper
afterEach(() => {
  view.unmount()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

beforeEach(() => {
  vi.resetAllMocks()
  publications.mockResolvedValue(['yolov8n', 'clrnet-yolov8n', 'yolo-llm'])
  create.mockImplementation(async (_, key) => job(key, key === 'clrnet-yolov8n' ? { roadGeometry: lane } : { llm }))
  vi.mocked(realtimeApi.frame).mockResolvedValue({
    detections: [], roadGeometry: { status: 'INSUFFICIENT_EVIDENCE', method: 'classical-lane-boundary-estimate-v1' },
  })
  vi.stubGlobal('URL', class extends URL {
    static createObjectURL() { return 'blob:frame' }
    static revokeObjectURL() {}
  })
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue()
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
  const context: Partial<CanvasRenderingContext2D> = { drawImage: vi.fn() }
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(context as CanvasRenderingContext2D)
  vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation(callback => callback(new Blob()))
})

async function sample() {
  view = mount(RealtimeFast)
  Object.defineProperties(view.get('video').element, {
    readyState: { value: 2 }, videoWidth: { value: 640 }, videoHeight: { value: 360 },
  })
  const input = view.get('input[type=file]')
  Object.defineProperty(input.element, 'files', { value: [new File([], 'clip.mp4')] })
  await input.trigger('change')
  await view.get('button.primary').trigger('click')
  await flushPromises()
  expect(realtimeApi.frame).toHaveBeenCalledWith('sample')
  return view.get('article.sample')
}

it('keeps classical geometry and runs the published LLM without a CLRNet release', async () => {
  publications.mockResolvedValue(['yolov8n', 'yolo-llm'])
  const card = await sample()
  expect(create.mock.calls).toEqual([['sample', 'yolo-llm']])
  expect(card.text()).toContain('classical-lane-boundary-estimate-v1')
  expect(card.text()).toContain('CLRNet · UNAVAILABLE')
  expect(card.text()).toContain('No published CLRNet release')
  expect(card.text()).toContain('Local LLM · COMPLETED')
  expect(card.text()).toContain('UNVERIFIED')
})

it('runs each published pipeline on the same frame and keeps both results', async () => {
  const card = await sample()
  expect(create.mock.calls).toEqual([['sample', 'clrnet-yolov8n'], ['sample', 'yolo-llm']])
  expect(card.text()).toContain('CLRNet · AVAILABLE')
  expect(card.get('polyline').attributes('points')).toBe('1,2 3,4')
  expect(card.text()).toContain('Local LLM · COMPLETED')
  expect(card.text()).toContain('UNVERIFIED')
})

it('still runs the LLM when the optional lane request is rejected', async () => {
  create.mockRejectedValueOnce(new Error('No approved published release for this pipeline'))
  const card = await sample()
  expect(create.mock.calls).toEqual([['sample', 'clrnet-yolov8n'], ['sample', 'yolo-llm']])
  expect(card.text()).toContain('CLRNet · FAILED')
  expect(card.text()).toContain('No approved published release')
  expect(card.text()).toContain('Local LLM · COMPLETED')
})

it('keeps lane predictions when LLM submission fails', async () => {
  create.mockResolvedValueOnce(job('clrnet-yolov8n', { roadGeometry: lane })).mockRejectedValueOnce(new Error('LLM offline'))
  const card = await sample()
  expect(card.text()).toContain('CLRNet · AVAILABLE')
  expect(card.find('polyline').exists()).toBe(true)
  expect(card.text()).toContain('Local LLM · FAILED')
  expect(card.text()).toContain('LLM offline')
})

it('shows the missing weights warning without presenting classical lines as CLRNet predictions', async () => {
  create.mockResolvedValueOnce(job('clrnet-yolov8n', { roadGeometry: {
    status: 'UNAVAILABLE', method: 'clrnet-unavailable-classical-fallback-v1',
    warning: 'CLRNet weights are not installed', laneLines: { left: [[1, 2], [3, 4]] },
  } }))
  const card = await sample()
  expect(card.text()).toContain('CLRNet · UNAVAILABLE')
  expect(card.text()).toContain('CLRNet weights are not installed')
  expect(card.find('polyline').exists()).toBe(false)
  expect(card.text()).toContain('Local LLM · COMPLETED')
})

it('continues to the LLM after an error polling the lane job', async () => {
  create.mockResolvedValueOnce({ ...job('clrnet-yolov8n', {}), status: 'QUEUED', resultJson: undefined })
  vi.mocked(analysisApi.get).mockRejectedValueOnce(new Error('Could not refresh lane job'))
  const card = await sample()
  expect(card.text()).toContain('CLRNet · PROCESSING')
  expect(card.text()).toContain('Local LLM · QUEUED')
  await vi.waitFor(() => expect(card.text()).toContain('Local LLM · COMPLETED'))
  expect(card.text()).toContain('CLRNet · FAILED')
  expect(card.text()).toContain('Could not refresh lane job')
})

it('never substitutes another published model for an unpublished LLM', async () => {
  publications.mockResolvedValue(['yolov8n', 'clrnet-yolov8n', 'yolo-llm-gemma3'])
  const card = await sample()
  expect(create.mock.calls).toEqual([['sample', 'clrnet-yolov8n']])
  expect(card.text()).toContain('CLRNet · AVAILABLE')
  expect(card.text()).toContain('Local LLM · UNAVAILABLE')
})
