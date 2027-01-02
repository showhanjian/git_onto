<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  focus: string
}>()

const emit = defineEmits<{
  (e: 'close'): void
}>()

const shortId = computed(() => {
  const parts = props.focus.split(/[#/:]/).filter(Boolean)
  return parts.length ? parts[parts.length - 1] : props.focus
})
</script>

<template>
  <aside class="drawer" :class="{ 'has-focus': !!focus }" aria-label="详情抽屉">
    <header class="drawer-head">
      <div class="drawer-title">
        <span class="drawer-kicker">详情</span>
        <h2>{{ focus ? shortId : '未选择资源' }}</h2>
      </div>
      <button
        v-if="focus"
        class="icon-btn"
        type="button"
        aria-label="关闭详情"
        title="关闭详情（Esc）"
        @click="emit('close')"
      >
        ×
      </button>
    </header>

    <div class="drawer-body">
      <template v-if="focus">
        <div class="focus-card">
          <span class="focus-label">资源标识</span>
          <code class="focus-id">{{ focus }}</code>
        </div>
        <p class="muted small">字段明细、反向引用与校验状态将在后续阶段于抽屉内展示。</p>
      </template>
      <div v-else class="drawer-empty">
        <div class="empty-mark" aria-hidden="true">▢</div>
        <p class="empty-title">选择一行或图中节点查看详情</p>
        <p class="muted small">选中后可在此查看字段、反向引用与校验状态。</p>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.drawer {
  display: flex;
  flex-direction: column;
  width: 340px;
  flex-shrink: 0;
  background: var(--surface);
  border-left: 1px solid var(--line);
  overflow: hidden;
}

.drawer-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding: 16px 16px 12px;
  border-bottom: 1px solid var(--line);
}

.drawer-title {
  min-width: 0;
}

.drawer-kicker {
  display: block;
  color: var(--muted);
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

.drawer-title h2 {
  margin: 2px 0 0;
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.drawer-body {
  flex: 1;
  padding: 16px;
  overflow-y: auto;
}

.focus-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--soft);
  margin-bottom: 12px;
}

.focus-label {
  color: var(--muted);
  font-size: 11.5px;
}

.focus-id {
  color: var(--ink);
  font-size: 12.5px;
  word-break: break-all;
}

.drawer-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 220px;
  padding: 24px 12px;
  text-align: center;
}

.empty-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  margin-bottom: 12px;
  border-radius: 14px;
  background: var(--soft);
  color: #9fb3c8;
  font-size: 20px;
}

.empty-title {
  margin: 0 0 4px;
  font-size: 13.5px;
  font-weight: 500;
}

.drawer-empty .small {
  margin: 0;
}

@media (max-width: 1100px) {
  .drawer {
    width: 288px;
  }
}
</style>
