import { request } from './http'
import type { QueryRequestBody, QueryResponse } from './types'

/** 统一只读查询入口：POST /api/v1/query。 */
export function queryConsole(body: QueryRequestBody): Promise<QueryResponse> {
  return request<QueryResponse>('/api/v1/query', {
    method: 'POST',
    body: JSON.stringify(body)
  })
}

export function describeLayer(layer: string): Promise<QueryResponse> {
  return queryConsole({ layer, verb: 'describe' })
}
