import { reactive } from 'vue'
import { fetchProfileConfig, fetchStatus, reloadStore } from '../api/console'
import { ApiError, errorMessage } from '../api/http'
import { describeLayer } from '../api/query'
import type { CatalogTarget, StatusSnapshot } from '../api/types'

export const LAYER_KEYS = ['L1', 'L2', 'L3', 'L4', 'L5', 'L6'] as const
export type LayerKey = (typeof LAYER_KEYS)[number]

export const LAYER_NAMES: Record<string, string> = {
  L1: '元模型层',
  L2: '本体层',
  L3: '事实层',
  L4: '事理层',
  L5: '行动层',
  L6: '治理层'
}

export const LAYER_COLORS: Record<string, string> = {
  L1: '#64748b',
  L2: '#0f766e',
  L3: '#1d6fa5',
  L4: '#6d28d9',
  L5: '#b45309',
  L6: '#be123c'
}

export interface LayerState {
  key: LayerKey
  name: string
  loaded: boolean
  enabled: boolean
  error: string
  targets: CatalogTarget[]
}

function initialLayers(): LayerState[] {
  return LAYER_KEYS.map((key) => ({
    key,
    name: LAYER_NAMES[key],
    loaded: false,
    enabled: false,
    error: '',
    targets: []
  }))
}

export const consoleStore = reactive({
  booted: false,
  booting: false,
  bootError: '',
  status: null as StatusSnapshot | null,
  statusError: '',
  reloading: false,
  reloadNotice: '',
  reloadError: '',
  home: { layer: 'L3' as string, target: null as string | null, pageSize: 50 },
  layers: initialLayers() as LayerState[]
})

let bootPromise: Promise<void> | null = null

export function bootstrap(): Promise<void> {
  if (!bootPromise) {
    bootPromise = doBootstrap()
  }
  return bootPromise
}

async function doBootstrap(): Promise<void> {
  consoleStore.booting = true
  consoleStore.bootError = ''
  await Promise.all([loadStatus(), loadConfig()])
  await refreshLayers()
  consoleStore.booted = true
  consoleStore.booting = false
}

export async function loadStatus(): Promise<void> {
  try {
    consoleStore.status = await fetchStatus()
    consoleStore.statusError = ''
  } catch (error) {
    consoleStore.status = null
    consoleStore.statusError = errorMessage(error)
  }
}

async function loadConfig(): Promise<void> {
  try {
    const items = await fetchProfileConfig()
    const valueOf = (key: string): unknown => items.find((item) => item.key === key)?.value
    const layer = valueOf('view.home.layer')
    if (typeof layer === 'string' && (LAYER_KEYS as readonly string[]).includes(layer)) {
      consoleStore.home.layer = layer
    }
    const target = valueOf('view.home.target')
    consoleStore.home.target = typeof target === 'string' && target ? target : null
    const pageSize = Number(valueOf('view.pageSize'))
    if (pageSize === 20 || pageSize === 50 || pageSize === 100) {
      consoleStore.home.pageSize = pageSize
    }
  } catch {
    // 配置读取失败时退回内置默认（L3 / 首个目标 / 50）
  }
}

/**
 * 逐层读取 describe；并发上限 2，避免占满后端查询并发额度（默认 4，超限返回 BUSY）。
 */
export async function refreshLayers(): Promise<void> {
  const queue = [...consoleStore.layers]
  const workers = Math.min(2, queue.length)
  await Promise.all(
    Array.from({ length: workers }, async () => {
      for (let layer = queue.shift(); layer; layer = queue.shift()) {
        await refreshLayer(layer)
      }
    })
  )
}

export async function refreshLayer(layer: LayerState): Promise<void> {
  try {
    const res = await describeLayer(layer.key)
    const catalog = res.catalog
    layer.name = catalog?.layerName || LAYER_NAMES[layer.key] || layer.key
    layer.targets = catalog?.targets ?? []
    layer.enabled = Boolean(catalog?.enabled) && layer.targets.length > 0
    layer.error = ''
  } catch (error) {
    layer.targets = []
    layer.enabled = false
    layer.error = errorMessage(error)
  } finally {
    layer.loaded = true
  }
}

export async function reloadFile(): Promise<void> {
  if (consoleStore.reloading) {
    return
  }
  consoleStore.reloading = true
  consoleStore.reloadNotice = ''
  consoleStore.reloadError = ''
  try {
    const result = await reloadStore()
    consoleStore.reloadNotice = `已重载 · ${result.elapsedMs} ms`
    await refreshLayers()
    await loadStatus()
  } catch (error) {
    consoleStore.reloadError = formatReloadError(error)
  } finally {
    consoleStore.reloading = false
  }
}

function formatReloadError(error: unknown): string {
  const message = errorMessage(error)
  if (error instanceof ApiError && error.details) {
    const line = error.details.line
    const column = error.details.column
    if (typeof line === 'number') {
      return column ? `${message}（第 ${line} 行，第 ${column} 列）` : `${message}（第 ${line} 行）`
    }
  }
  return message
}

export function layerOf(key: string): LayerState | undefined {
  return consoleStore.layers.find((layer) => layer.key === key)
}

export function totalCount(layer: LayerState): number {
  return layer.targets.reduce((sum, target) => sum + (Number(target.count) || 0), 0)
}
