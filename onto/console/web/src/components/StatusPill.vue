<script setup lang="ts">
import { computed } from 'vue'
import { consoleStore, reloadFile } from '../stores/console'

type Tone = 'ok' | 'dirty' | 'stale' | 'error' | 'loading'

const tone = computed<Tone>(() => {
  if (consoleStore.statusError) {
    return 'error'
  }
  const status = consoleStore.status
  if (!status) {
    return 'loading'
  }
  if (status.parseError) {
    return 'error'
  }
  if (status.stale) {
    return 'stale'
  }
  if (status.worktreeDirty) {
    return 'dirty'
  }
  return 'ok'
})

const label = computed(() => {
  if (tone.value === 'loading') {
    return '加载中'
  }
  if (consoleStore.statusError) {
    return '服务不可用'
  }
  const status = consoleStore.status
  if (status?.parseError) {
    return '解析失败'
  }
  if (tone.value === 'stale') {
    return 'TTL 已变更'
  }
  if (tone.value === 'dirty') {
    return '工作区有未提交改动'
  }
  return '已加载'
})

const shortFingerprint = computed(() => {
  const fingerprint = consoleStore.status?.fingerprint
  if (!fingerprint) {
    return '—'
  }
  return fingerprint.replace(/^sha256:/, '').slice(0, 8)
})

const tooltip = computed(() => {
  const lines: string[] = []
  const status = consoleStore.status
  if (consoleStore.statusError) {
    lines.push(consoleStore.statusError)
  }
  if (status) {
    lines.push(`指纹：${status.fingerprint ?? '—'}`)
    if (status.loadedAt) {
      lines.push(`加载时间：${status.loadedAt}`)
    }
    if (status.stale) {
      lines.push('磁盘内容已变化，点击「重载」更新内存仓')
    }
    if (status.parseError) {
      lines.push(`第 ${status.parseError.line} 行第 ${status.parseError.column} 列：${status.parseError.message}`)
    }
  }
  return lines.join('\n')
})
</script>

<template>
  <div class="status-area">
    <span class="status-pill" :class="`is-${tone}`" :title="tooltip">
      <span class="dot" aria-hidden="true"></span>
      <span class="status-label">{{ label }}</span>
      <code class="fp">{{ shortFingerprint }}</code>
    </span>
    <button class="reload-btn" type="button" :disabled="consoleStore.reloading" @click="reloadFile">
      {{ consoleStore.reloading ? '重载中…' : '重载' }}
    </button>
    <span v-if="consoleStore.reloadError" class="reload-note is-error" role="alert">
      {{ consoleStore.reloadError }}
    </span>
    <span v-else-if="consoleStore.reloadNotice" class="reload-note" role="status">
      {{ consoleStore.reloadNotice }}
    </span>
  </div>
</template>

<style scoped>
.status-area {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 30px;
  padding: 0 10px;
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.09);
  font-size: 12.5px;
  white-space: nowrap;
}

.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #94a3b8;
  box-shadow: 0 0 0 2px rgba(148, 163, 184, 0.25);
}

.is-ok .dot {
  background: #34d399;
  box-shadow: 0 0 0 2px rgba(52, 211, 153, 0.25);
}

.is-dirty .dot {
  background: #fbbf24;
  box-shadow: 0 0 0 2px rgba(251, 191, 36, 0.25);
}

.is-stale .dot {
  background: #fb923c;
  box-shadow: 0 0 0 2px rgba(251, 146, 60, 0.25);
}

.is-error .dot {
  background: #f87171;
  box-shadow: 0 0 0 2px rgba(248, 113, 113, 0.28);
}

.is-loading .dot {
  animation: pulse 1.2s ease-in-out infinite;
}

.fp {
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(0, 0, 0, 0.18);
  color: #cfe4f4;
  font-size: 11.5px;
  letter-spacing: 0.03em;
}

.reload-btn {
  height: 30px;
  padding: 0 12px;
  border: 1px solid rgba(255, 255, 255, 0.26);
  border-radius: 9px;
  background: transparent;
  color: #f2f7fb;
  font-size: 12.5px;
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease;
}

.reload-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.14);
  border-color: rgba(255, 255, 255, 0.4);
}

.reload-btn:disabled {
  cursor: progress;
  opacity: 0.6;
}

.reload-note {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #b9e7d4;
  font-size: 12px;
}

.reload-note.is-error {
  color: #fecaca;
}

@keyframes pulse {
  0%,
  100% {
    opacity: 0.45;
  }
  50% {
    opacity: 1;
  }
}
</style>
