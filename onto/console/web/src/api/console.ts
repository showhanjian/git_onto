import { request } from './http'
import type { ProfileConfigItem, ReloadResult, StatusSnapshot } from './types'

export function fetchStatus(): Promise<StatusSnapshot> {
  return request<StatusSnapshot>('/api/v1/status')
}

export function fetchProfileConfig(): Promise<ProfileConfigItem[]> {
  return request<ProfileConfigItem[]>('/api/v1/profile/config')
}

export function reloadStore(): Promise<ReloadResult> {
  return request<ReloadResult>('/api/v1/reload', {
    method: 'POST',
    headers: { 'X-Console-Intent': 'apply' }
  })
}
