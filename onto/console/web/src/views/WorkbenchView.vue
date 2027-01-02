<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppHeader from '../components/AppHeader.vue'
import DrawerShell from '../components/DrawerShell.vue'
import LayerNav from '../components/LayerNav.vue'
import {
  LAYER_COLORS,
  LAYER_KEYS,
  LAYER_NAMES,
  consoleStore,
  refreshLayer,
  totalCount,
  type LayerState
} from '../stores/console'

type ViewMode = 'table' | 'graph'

const route = useRoute()
const router = useRouter()
const retrying = ref(false)

function queryString(value: unknown): string {
  if (typeof value === 'string') return value
  if (Array.isArray(value) && typeof value[0] === 'string') return value[0]
  return ''
}

function isLayerKey(value: string): boolean {
  return (LAYER_KEYS as readonly string[]).includes(value)
}

const view = computed<ViewMode>(() => (queryString(route.query.view) === 'graph' ? 'graph' : 'table'))
const focus = computed(() => queryString(route.query.focus))
const page = computed(() => {
  const value = Number(queryString(route.query.page))
  return Number.isInteger(value) && value > 0 ? value : 0
})

const activeLayerKey = computed(() => {
  const raw = queryString(route.query.layer).toUpperCase()
  if (isLayerKey(raw)) {
    return raw
  }
  const homeLayer = consoleStore.home.layer
  let candidate = isLayerKey(homeLayer) ? homeLayer : 'L3'
  if (consoleStore.booted) {
    const home = consoleStore.layers.find((layer) => layer.key === candidate)
    if (home && home.loaded && !home.enabled && !home.error) {
      const firstEnabled = consoleStore.layers.find((layer) => layer.enabled && layer.targets.length > 0)
      if (firstEnabled) {
        candidate = firstEnabled.key
      }
    }
  }
  return candidate
})

const activeLayer = computed<LayerState | undefined>(() =>
  consoleStore.layers.find((layer) => layer.key === activeLayerKey.value)
)

const activeTargetKey = computed(() => {
  const layer = activeLayer.value
  if (!layer || !layer.enabled || layer.targets.length === 0) {
    return ''
  }
  const requested = queryString(route.query.target)
  if (requested && layer.targets.some((target) => target.key === requested)) {
    return requested
  }
  if (
    activeLayerKey.value === consoleStore.home.layer &&
    consoleStore.home.target &&
    layer.targets.some((target) => target.key === consoleStore.home.target)
  ) {
    return consoleStore.home.target
  }
  return layer.targets[0].key
})

const activeTarget = computed(() =>
  activeLayer.value?.targets.find((target) => target.key === activeTargetKey.value)
)

const layerDisplayName = computed(
  () => activeLayer.value?.name || LAYER_NAMES[activeLayerKey.value] || '语义层'
)

const layerColor = computed(() => LAYER_COLORS[activeLayerKey.value] || '#64748b')

/** 规范化 URL 状态：四元组 layer / target / focus / view + 下钻（plane/inspect/category）+ 分页（page/size）。 */
function canonicalQuery(): Record<string, string> {
  const next: Record<string, string> = {}
  const layerKey = activeLayerKey.value
  if (!layerKey) {
    return next
  }
  next.layer = layerKey
  const targetKey = activeTargetKey.value
  if (targetKey) {
    next.target = targetKey
  }
  next.view = view.value
  if (focus.value) {
    next.focus = focus.value
  }
  if (view.value === 'table') {
    const rawPage = queryString(route.query.page)
    const pageNumber = Number(rawPage)
    if (rawPage && Number.isInteger(pageNumber) && pageNumber > 0) {
      next.page = String(pageNumber)
    }
    const rawSize = queryString(route.query.size)
    const sizeNumber = Number(rawSize)
    if (rawSize && (sizeNumber === 20 || sizeNumber === 50 || sizeNumber === 100)) {
      next.size = String(sizeNumber)
    }
  } else {
    const plane = queryString(route.query.plane)
    if (plane === '1' || plane === '2' || plane === '3') {
      next.plane = plane
    }
    const inspect = queryString(route.query.inspect)
    if (inspect) {
      next.inspect = inspect
    }
    const category = queryString(route.query.category)
    if (category) {
      next.category = category
    }
  }
  return next
}

function queryStringOf(source: Record<string, unknown>): string {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(source)) {
    if (typeof value === 'string' && value) {
      params.append(key, value)
    }
  }
  return params.toString()
}

function canonicalize(): void {
  if (!consoleStore.booted) {
    return
  }
  const next = canonicalQuery()
  if (!next.layer || queryStringOf(route.query) === new URLSearchParams(next).toString()) {
    return
  }
  void router.replace({ path: '/', query: next })
}

watch(
  () => [
    consoleStore.booted,
    route.query,
    consoleStore.home.layer,
    consoleStore.home.target,
    consoleStore.layers
      .map((layer) => `${layer.key}:${layer.loaded ? 1 : 0}:${layer.enabled ? 1 : 0}:${layer.targets.length}`)
      .join(',')
  ],
  canonicalize,
  { immediate: true }
)

function replaceQuery(patch: Record<string, string | undefined>): void {
  const next: Record<string, string> = {}
  for (const [key, value] of Object.entries(route.query)) {
    if (typeof value === 'string' && value && !(key in patch)) {
      next[key] = value
    }
  }
  for (const [key, value] of Object.entries(patch)) {
    if (value !== undefined && value !== '') {
      next[key] = value
    }
  }
  void router.replace({ path: '/', query: next })
}

function selectLayer(key: string): void {
  const layer = consoleStore.layers.find((item) => item.key === key)
  if (!layer) {
    return
  }
  if (layer.loaded && !layer.enabled && !layer.error) {
    return
  }
  const preferred = layer.targets.find((target) => target.key === consoleStore.home.target)
  const target = preferred ?? layer.targets[0]
  replaceQuery({
    layer: key,
    target: target?.key,
    focus: undefined,
    page: undefined,
    size: undefined,
    plane: undefined,
    inspect: undefined,
    category: undefined
  })
}

function selectTarget(key: string): void {
  replaceQuery({
    target: key,
    focus: undefined,
    page: undefined,
    size: undefined,
    plane: undefined,
    inspect: undefined,
    category: undefined
  })
}

function setView(nextView: ViewMode): void {
  replaceQuery({
    view: nextView,
    page: undefined,
    plane: nextView === 'graph' ? '1' : undefined,
    inspect: undefined,
    category: undefined
  })
}

function clearFocus(): void {
  replaceQuery({ focus: undefined })
}

async function retryLayer(): Promise<void> {
  const layer = activeLayer.value
  if (!layer || retrying.value) {
    return
  }
  retrying.value = true
  try {
    await refreshLayer(layer)
  } finally {
    retrying.value = false
  }
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && focus.value) {
    event.preventDefault()
    clearFocus()
  }
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="console-shell">
    <AppHeader />
    <div class="console-body">
      <LayerNav :layers="consoleStore.layers" :active="activeLayerKey" @select="selectLayer" />

      <main class="main-area">
        <header class="main-head">
          <div class="head-title">
            <span class="layer-badge" :style="{ '--layer-color': layerColor }">{{ activeLayerKey }}</span>
            <div class="head-text">
              <h1>{{ layerDisplayName }}</h1>
              <p class="head-sub">
                <template v-if="activeLayer && activeLayer.enabled">
                  {{ activeLayer.targets.length }} 个目标 · {{ totalCount(activeLayer) }} 条实例 · 数据源 TTL
                </template>
                <template v-else-if="activeLayer && activeLayer.error">目录加载失败</template>
                <template v-else-if="activeLayer && activeLayer.loaded">该层未绑定目标</template>
                <template v-else>正在读取层目录…</template>
              </p>
            </div>
          </div>

          <div class="view-toggle" role="tablist" aria-label="视图切换">
            <button
              class="view-tab"
              :class="{ active: view === 'table' }"
              type="button"
              role="tab"
              :aria-selected="view === 'table'"
              @click="setView('table')"
            >
              表视图
            </button>
            <button
              class="view-tab"
              :class="{ active: view === 'graph' }"
              type="button"
              role="tab"
              :aria-selected="view === 'graph'"
              @click="setView('graph')"
            >
              图视图
            </button>
          </div>
        </header>

        <section v-if="!consoleStore.booted" class="state-card" aria-busy="true">
          <div class="skeleton skeleton-title"></div>
          <div class="skeleton"></div>
          <div class="skeleton skeleton-short"></div>
          <p class="muted small">正在加载 Profile 与层目录…</p>
        </section>

        <section v-else-if="activeLayer && activeLayer.error" class="state-card is-error" role="alert">
          <h2>该层目录加载失败</h2>
          <p>{{ activeLayer.error }}</p>
          <button class="btn" type="button" :disabled="retrying" @click="retryLayer">
            {{ retrying ? '重试中…' : '重试' }}
          </button>
        </section>

        <section v-else-if="!activeLayer || !activeLayer.enabled" class="state-card">
          <h2>该层未绑定目标</h2>
          <p>该层未绑定目标，可在配置页从 TTL 发现。</p>
          <p class="muted small">当前层：{{ activeLayerKey }} · 请选择左侧已启用的层继续查看。</p>
        </section>

        <template v-else>
          <nav class="target-tabs" role="tablist" aria-label="目标切换">
            <button
              v-for="target in activeLayer.targets"
              :key="target.key"
              class="target-tab"
              :class="{ active: target.key === activeTargetKey }"
              type="button"
              role="tab"
              :aria-selected="target.key === activeTargetKey"
              @click="selectTarget(target.key)"
            >
              <span>{{ target.label || target.key }}</span>
              <span class="tab-count">{{ target.count }}</span>
            </button>
          </nav>

          <section class="view-body" :aria-label="view === 'table' ? '表视图' : '图视图'">
            <div class="view-placeholder">
              <div class="placeholder-mark" aria-hidden="true">{{ view === 'table' ? '▤' : '◉' }}</div>
              <h2>{{ view === 'table' ? '表视图容器' : '图视图容器' }}</h2>
              <p class="placeholder-meta">
                目标 <code>{{ activeTargetKey }}</code>
                · 实例 {{ activeTarget?.count ?? 0 }} 条
                · 字段 {{ activeTarget?.fields.length ?? 0 }} 个
                <template v-if="view === 'table' && page > 0"> · 第 {{ page + 1 }} 页</template>
              </p>
              <p class="muted small">
                {{
                  view === 'table'
                    ? '列、筛选与分页将在后续阶段按字段描述符渲染。'
                    : '三层图与类目下钻将在后续阶段接入。'
                }}
              </p>
            </div>
          </section>
        </template>
      </main>

      <DrawerShell :focus="focus" @close="clearFocus" />
    </div>
  </div>
</template>

<style scoped>
.console-shell {
  display: flex;
  flex-direction: column;
  height: 100vh;
  min-height: 0;
}

.console-body {
  display: flex;
  flex: 1;
  min-height: 0;
}

.main-area {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.main-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 24px 12px;
}

.head-title {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.layer-badge {
  --layer-color: var(--blue);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 12px;
  background: color-mix(in srgb, var(--layer-color) 12%, white);
  color: var(--layer-color);
  font-family: var(--font-mono);
  font-size: 14px;
  font-weight: 600;
}

.head-text {
  min-width: 0;
}

.head-text h1 {
  margin: 0;
  font-size: 19px;
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: 0.01em;
}

.head-sub {
  margin: 2px 0 0;
  color: var(--muted);
  font-size: 12.5px;
}

.view-toggle {
  display: inline-flex;
  padding: 3px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
  flex-shrink: 0;
}

.view-tab {
  min-width: 68px;
  padding: 5px 12px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--muted);
  font-size: 13px;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease;
}

.view-tab:hover {
  color: var(--ink);
}

.view-tab.active {
  background: var(--blue-bg);
  color: var(--blue);
  font-weight: 600;
}

.target-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 0 24px;
  border-bottom: 1px solid var(--line);
  overflow-x: auto;
}

.target-tab {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 9px 12px 8px;
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--muted);
  font-size: 13.5px;
  white-space: nowrap;
  cursor: pointer;
  transition: color 0.15s ease, border-color 0.15s ease;
}

.target-tab:hover {
  color: var(--ink);
}

.target-tab.active {
  color: var(--blue);
  border-bottom-color: var(--blue);
  font-weight: 600;
}

.tab-count {
  padding: 0 6px;
  border-radius: 999px;
  background: var(--soft);
  color: var(--muted);
  font-family: var(--font-mono);
  font-size: 11.5px;
  line-height: 18px;
}

.target-tab.active .tab-count {
  background: var(--blue-bg);
  color: var(--blue);
}

.view-body {
  flex: 1;
  min-height: 0;
  padding: 20px 24px 24px;
  overflow: auto;
}

.view-placeholder {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 320px;
  height: 100%;
  padding: 32px;
  border: 1px dashed #c7d7e6;
  border-radius: var(--radius);
  background: var(--surface);
  text-align: center;
}

.placeholder-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 52px;
  height: 52px;
  margin-bottom: 14px;
  border-radius: 16px;
  background: var(--blue-bg);
  color: var(--blue);
  font-size: 22px;
}

.view-placeholder h2 {
  margin: 0 0 6px;
  font-size: 16px;
  font-weight: 600;
}

.placeholder-meta {
  margin: 0 0 6px;
  color: var(--ink);
  font-size: 13px;
}

.placeholder-meta code {
  padding: 1px 6px;
  border-radius: 5px;
  background: var(--soft);
  color: var(--blue);
  font-size: 12px;
}

.view-placeholder .small {
  margin: 0;
}

.state-card {
  margin: 24px;
  padding: 28px;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  background: var(--surface);
  box-shadow: var(--shadow-sm);
}

.state-card h2 {
  margin: 0 0 8px;
  font-size: 16px;
  font-weight: 600;
}

.state-card p {
  margin: 0 0 8px;
  max-width: 560px;
}

.state-card.is-error {
  border-color: #f3c4c4;
  background: #fffafa;
}

.state-card.is-error h2 {
  color: var(--red);
}

.state-card.is-error .btn {
  margin-top: 8px;
}

.skeleton {
  height: 12px;
  margin-bottom: 12px;
  border-radius: 6px;
  background: linear-gradient(90deg, #eef4f9 25%, #f7fafc 37%, #eef4f9 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s ease infinite;
}

.skeleton-title {
  width: 38%;
  height: 18px;
}

.skeleton-short {
  width: 55%;
  margin-bottom: 18px;
}

@keyframes shimmer {
  0% {
    background-position: 100% 50%;
  }
  100% {
    background-position: 0 50%;
  }
}

@media (max-width: 900px) {
  .main-head {
    padding: 14px 16px 10px;
  }

  .target-tabs {
    padding: 0 12px;
  }

  .view-body {
    padding: 16px;
  }
}
</style>
