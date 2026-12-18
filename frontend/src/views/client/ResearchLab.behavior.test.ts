import { mount } from '@vue/test-utils'
import { describe, expect, it, vi, beforeEach } from 'vitest'
import ResearchLab from './ResearchLab.vue'
import { analysisApi, assetApi } from '../../api'

vi.mock('../../api', () => ({
  assetApi: { list: vi.fn(), upload: vi.fn() },
  analysisApi: { publishedPipelines: vi.fn(), experiment: vi.fn(), get: vi.fn() },
}))

describe('ResearchLab behavioral guardrails', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(analysisApi.publishedPipelines).mockResolvedValue(['yolov8n'])
    vi.mocked(assetApi.list).mockResolvedValue([{ id: 'asset-1', originalName: 'scene.jpg', type: 'IMAGE', sizeBytes: 10 } as any])
    vi.mocked(analysisApi.experiment).mockResolvedValue({ id: 'job-1', assetName: 'scene.jpg', modelKey: 'yolov8n', status: 'COMPLETED', resultJson: '{"detectionCounts":{"car":2}}' } as any)
  })

  it('loads existing media and starts only an enabled registered pipeline', async () => {
    const wrapper = mount(ResearchLab)
    await vi.waitFor(() => expect(wrapper.find('select').element.value).toBe('asset-1'))
    expect(wrapper.find('input[type=checkbox][disabled]').exists()).toBe(true)
    await wrapper.get('button.primary').trigger('click')
    await vi.waitFor(() => expect(analysisApi.experiment).toHaveBeenCalled())
    expect(vi.mocked(analysisApi.experiment).mock.calls[0]).toEqual(['asset-1', 'yolov8n'])
    expect(wrapper.text()).toContain('pipeline runs')
  })

  it('excludes unverified model claims from the comparison table', async () => {
    const result = { detectionCounts: {}, llm: {
      verificationStatus: 'UNVERIFIED', status: 'COMPLETED',
      rawAnswer: { summary: 'A red car is visible', riskAssessment: { overallLevel: 'HIGH' } },
    } }
    vi.mocked(analysisApi.experiment).mockResolvedValue({
      id: 'blind-test', assetName: 'black.png', modelKey: 'yolo-llm', status: 'COMPLETED',
      resultJson: JSON.stringify(result),
    } as any)
    const wrapper = mount(ResearchLab)
    await vi.waitFor(() => expect(wrapper.find('select').element.value).toBe('asset-1'))
    await wrapper.get('button.primary').trigger('click')
    await vi.waitFor(() => expect(wrapper.get('tbody').text()).toContain('UNVERIFIED'))
    expect(wrapper.get('tbody').text()).not.toMatch(/HIGH|red car/i)
    expect(wrapper.find('.experiment-results > article > p').text()).toMatch(/excluded from comparison/)
  })

  it('keeps the submitted experiment ID when refresh times out', async () => {
    vi.mocked(analysisApi.experiment).mockResolvedValue({id:'pending-job',status:'QUEUED'} as any)
    vi.mocked(analysisApi.get).mockRejectedValue(new Error('Request timed out'))
    const view=mount(ResearchLab)
    await vi.waitFor(()=>expect(view.find('select').element.value).toBe('asset-1'))
    await view.get('button.primary').trigger('click')
    await vi.waitFor(()=>expect(view.get('[role=alert]').text()).toContain('pending-job'),{timeout:3000})
    expect(view.get('[role=alert]').text()).toContain('timed out')
    expect(view.findAll('input').some(i=>i.element.value==='pending-job')).toBe(true)
    expect(analysisApi.experiment).toHaveBeenCalledTimes(1)
  })

  it('shows the backend failure reason for a failed job',async()=>{
    vi.mocked(analysisApi.experiment).mockResolvedValue({id:'failure',status:'FAILED',errorMessage:'Worker unavailable'} as any)
    const view=mount(ResearchLab)
    await vi.waitFor(()=>expect(view.find('select').element.value).toBe('asset-1'))
    await view.get('button.primary').trigger('click')
    await vi.waitFor(()=>expect(view.get('.experiment-results').text()).toContain('Worker unavailable'))
    expect(view.get('tbody').text()).toContain('FAILED')
  })

  it('disables execution when no test data is selected', async () => {
    vi.mocked(assetApi.list).mockResolvedValue([])
    const wrapper = mount(ResearchLab)
    await vi.waitFor(() => expect(wrapper.get('button.primary').attributes('disabled')).toBeDefined())
    expect(wrapper.text()).toContain('Run Selected Pipelines')
  })
})
