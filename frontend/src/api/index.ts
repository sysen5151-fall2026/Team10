import type { Asset, Job, User, Vehicle, VehicleModel } from '../types'
import type { CaptureMetadata } from '../captureMetadata'
import { request } from './request'

export const authApi = {
  login: (username: string, password: string) => request<{ token: string; user: User }>('/auth/login', { method: 'POST', body: JSON.stringify({ username, password }) }),
  me: () => request<User>('/auth/me'),
}
export const workspaceApi = { get: () => request<{ role: string; modules: string[]; organization: string }>('/workspace') }
export const assetApi = {
  list: () => request<Asset[]>('/assets'),
  upload: (file: File, capture: CaptureMetadata, temporary = false, vehicleId = '') => {
    const form = new FormData()
    form.append('file', file)
    form.append('capturedAt', capture.capturedAt)
    form.append('sourceId', capture.sourceId)
    const vehicleQuery = vehicleId ? `&vehicleId=${vehicleId}` : ''
    return request<Asset>(`/assets/upload?temporary=${temporary}${vehicleQuery}`, { method: 'POST', body: form })
  },
}
export const analysisApi = {
  publishedPipelines: async () => {
    const releases = await request<{pipeline: string; status: string}[]>('/releases')
    return [...new Set(releases.filter(r => r.status === 'PUBLISHED').map(r => r.pipeline))]
  },
  experiment: (assetId: string, modelKey: string) => request<Job>('/experiments', {method:'POST', body:JSON.stringify({assetId,modelKey})}),
  replay: (id:string) => request<Job>('/experiments/'+encodeURIComponent(id)+'/replay',{method:'POST'}),
  snapshot: (id:string) => request<Record<string,unknown>>('/experiments/'+encodeURIComponent(id)),
  list: () => request<Job[]>('/jobs'),
  create: (assetId: string, modelKey: string) => request<Job>('/jobs', { method: 'POST', body: JSON.stringify({ assetId, modelKey }) }),
  get: (id: string, signal?: AbortSignal) => request<Job>(`/jobs/${id}`, {signal}),
}
export const realtimeApi = {
  frame: (assetId: string) => request<any>('/realtime/frame', { method: 'POST', body: JSON.stringify({ assetId }) }),
}
export const adminApi = {
  overview: () => request<Record<string, number | string>>('/admin/overview'),
  users: () => request<User[]>('/admin/users'),
  deactivateUser: (id: string) => request<User>(`/admin/users/${encodeURIComponent(id)}/deactivate`, { method: 'PUT' }),
}
export const vehicleApi = { list: () => request<Vehicle[]>('/vehicles'), models: () => request<VehicleModel[]>('/vehicles/models') }
