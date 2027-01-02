<script setup lang="ts">
import { computed } from 'vue'
import StatusPill from './StatusPill.vue'
import { consoleStore } from '../stores/console'

const profileName = computed(() => {
  const profile = consoleStore.status?.profile
  return profile && profile.trim() ? profile.trim() : ''
})
</script>

<template>
  <header class="app-header">
    <div class="brand">
      <span class="brand-mark" aria-hidden="true">◈</span>
      <span class="brand-name">操作本体 · 通用管理端</span>
      <span v-if="profileName" class="profile-chip" :title="`当前 Profile：${profileName}`">{{ profileName }}</span>
    </div>

    <div class="search-slot">
      <button class="search-trigger" type="button" disabled title="全局检索将在后续阶段接入">
        <span class="search-icon" aria-hidden="true">⌕</span>
        <span>检索资源…</span>
        <kbd>/</kbd>
      </button>
    </div>

    <div class="header-right">
      <StatusPill />
    </div>
  </header>
</template>

<style scoped>
.app-header {
  display: flex;
  align-items: center;
  gap: 24px;
  height: 56px;
  padding: 0 20px;
  background: linear-gradient(90deg, var(--navy) 0%, var(--navy-2) 100%);
  color: #f2f7fb;
  box-shadow: 0 2px 10px rgba(11, 42, 66, 0.22);
  position: relative;
  z-index: 10;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex-shrink: 0;
}

.brand-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.14);
  color: #9fd3f5;
  font-size: 15px;
}

.brand-name {
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.02em;
  white-space: nowrap;
}

.profile-chip {
  padding: 1px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.12);
  color: #c9e2f4;
  font-size: 12px;
  font-family: var(--font-mono);
  white-space: nowrap;
}

.search-slot {
  flex: 1;
  display: flex;
  justify-content: center;
  min-width: 0;
}

.search-trigger {
  display: flex;
  align-items: center;
  gap: 8px;
  width: min(420px, 100%);
  height: 34px;
  padding: 0 12px;
  border: 1px solid rgba(255, 255, 255, 0.18);
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.08);
  color: #b9d3e6;
  font-size: 13px;
  cursor: not-allowed;
}

.search-trigger span:nth-child(2) {
  flex: 1;
  text-align: left;
}

.search-icon {
  font-size: 15px;
  line-height: 1;
}

.search-trigger kbd {
  padding: 0 6px;
  border: 1px solid rgba(255, 255, 255, 0.24);
  border-radius: 5px;
  font-size: 11px;
  line-height: 18px;
  color: #cfe3f2;
  background: rgba(0, 0, 0, 0.16);
}

.header-right {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  margin-left: auto;
}

@media (max-width: 900px) {
  .app-header {
    gap: 12px;
    padding: 0 12px;
  }

  .profile-chip {
    display: none;
  }
}
</style>
