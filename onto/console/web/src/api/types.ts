/** 统一查询协议与状态接口的类型定义（与 design.md §5、§6 对齐）。 */

export interface FieldSchema {
  key: string
  label: string
  datatype: string
  ref?: string
  cardinality: 'one' | 'many'
  facet?: string
  filterable: boolean
  sortable: boolean
}

export interface QuerySchema {
  layer: string | null
  target: string | null
  layerName: string
  fields: FieldSchema[]
}

export interface QueryMeta {
  source: string
  fingerprint: string
  worktreeDirty: boolean
  stale: boolean
  truncated: boolean
  itemsTruncated: boolean
  elapsedMs: number
  profile: string
  generatedAt: string
}

export interface CatalogTarget {
  key: string
  label: string
  layer: string
  type: string
  count: number
  editable: string | boolean
  fields: string[]
  relations: string[]
}

export interface Catalog {
  layer?: string
  layerName?: string
  enabled: boolean
  targets?: CatalogTarget[]
  groups?: unknown[]
}

export interface QueryResponse {
  schema: QuerySchema
  rows: Record<string, unknown>[]
  total: number
  meta: QueryMeta
  catalog?: Catalog
}

export type Verb = 'describe' | 'list' | 'get' | 'search' | 'validate' | 'neighbors'

export interface QueryRequestBody {
  layer?: string
  target?: string
  verb: Verb
  id?: string
  select?: string[]
  where?: Record<string, unknown>
  orderBy?: { field: string; dir?: 'asc' | 'desc' | 'none' }[]
  page?: { from?: number; size?: number }
  include?: string[]
  plane?: number
  focus?: string
  inspect?: string
  category?: string
}

export interface ParseError {
  line: number
  column: number
  message: string
}

export interface StatusSnapshot {
  fingerprint: string | null
  worktreeDirty: boolean
  loadedAt: string | null
  stale: boolean
  parseError: ParseError | null
  profile: string | null
}

export interface ReloadResult {
  fingerprint: string
  elapsedMs: number
}

export interface ProfileConfigItem {
  key: string
  value: unknown
  source: string
  default: unknown
  editable: boolean
  hint?: string
}
