<script setup lang="ts">
import { LAYER_COLORS, totalCount, type LayerState } from '../stores/console'

defineProps<{
  layers: LayerState[]
  active: string
}>()

const emit = defineEmits<{
  (e: 'select', key: string): void
}>()

function isDisabled(layer: LayerState): boolean {
  return layer.loaded && !layer.enabled && !layer.error
}
</script>

<template>
  <nav class="layer-nav" aria-label="层导航">
    <div class="nav-title">语义层</div>
    <ul class="nav-list">
      <li v-for="layer in layers" :key="layer.key">
        <button
          class="nav-item"
          :class="{ active: layer.key === active, disabled: isDisabled(layer), failed: !!layer.error }"
          type="button"
          :disabled="isDisabled(layer)"
          :aria-current="layer.key === active ? 'page' : undefined"
          :style="{ '--layer-color': LAYER_COLORS[layer.key] || '#64748b' }"
          @click="emit('select', layer.key)"
        >
          <span class="nav-code">{{ layer.key }}</span>
          <span class="nav-text">
            <span class="nav-name">{{ layer.name }}</span>
            <span v-if="isDisabled(layer)" class="nav-sub">未启用</span>
            <span v-else-if="layer.error" class="nav-sub is-error">加载失败</span>
            <span v-else-if="!layer.loaded" class="nav-sub">加载中…</span>
            <span v-else class="nav-sub">{{ layer.targets.length }} 个目标</span>
          </span>
          <span
            v-if="layer.enabled"
            class="nav-count"
            :title="`本层实例共 ${totalCount(layer)} 条`"
          >
            {{ totalCount(layer) }}
          </span>
        </button>
      </li>
    </ul>
    <div class="nav-foot">L1 → L6 固定层序</div>
  </nav>
</template>

<style scoped>
.layer-nav {
  display: flex;
  flex-direction: column;
  width: 212px;
  flex-shrink: 0;
  padding: 18px 12px 14px;
  background: var(--surface);
  border-right: 1px solid var(--line);
  overflow-y: auto;
}

.nav-title {
  padding: 0 10px 10px;
  color: var(--muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

.nav-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.nav-item {
  --layer-color: var(--slate);
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 9px 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease;
}

.nav-item:hover:not(:disabled) {
  background: var(--soft);
}

.nav-item.active {
  background: color-mix(in srgb, var(--layer-color) 10%, white);
  border-color: color-mix(in srgb, var(--layer-color) 38%, white);
}

.nav-item.disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.nav-code {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 26px;
  flex-shrink: 0;
  border-radius: 8px;
  background: color-mix(in srgb, var(--layer-color) 12%, white);
  color: var(--layer-color);
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 600;
}

.nav-item.active .nav-code {
  background: var(--layer-color);
  color: #ffffff;
}

.nav-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
}

.nav-name {
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.nav-sub {
  color: var(--muted);
  font-size: 11.5px;
  line-height: 1.35;
}

.nav-sub.is-error {
  color: var(--red);
}

.nav-count {
  flex-shrink: 0;
  min-width: 26px;
  padding: 1px 6px;
  border-radius: 999px;
  background: var(--soft);
  color: var(--muted);
  font-family: var(--font-mono);
  font-size: 11.5px;
  text-align: center;
}

.nav-item.active .nav-count {
  background: #ffffff;
  color: var(--layer-color);
  font-weight: 600;
}

.nav-foot {
  margin-top: auto;
  padding: 14px 10px 0;
  color: #93a5b8;
  font-size: 11.5px;
}

@media (max-width: 900px) {
  .layer-nav {
    width: 172px;
  }
}
</style>
