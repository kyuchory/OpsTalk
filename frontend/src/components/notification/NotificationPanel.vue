<script setup lang="ts">
import { computed, onMounted, onUnmounted } from 'vue'
import { useNotificationsStore } from '@/stores/notifications'
import NotificationItem from './NotificationItem.vue'
import StatusNote from '@/components/common/StatusNote.vue'

// 메인 화면 오른쪽 실시간 알림 (docs/10 1장·6장)
const store = useNotificationsStore()

const STATUS_LABELS = {
  idle: '연결 안 됨',
  connecting: '연결 중',
  open: '실시간',
  reconnecting: '재연결 중',
} as const

const statusLabel = computed(() => STATUS_LABELS[store.status])

onMounted(() => store.start())
onUnmounted(() => store.stop())
</script>

<template>
  <section class="panel" aria-label="실시간 알림">
    <header class="head">
      <h2>실시간 알림</h2>
      <span class="status" :class="store.status" role="status">{{ statusLabel }}</span>
    </header>
    <StatusNote v-if="store.loadError" kind="error" class="note">{{ store.loadError }}</StatusNote>
    <ul v-if="store.latestFirst.length" class="list">
      <NotificationItem v-for="n in store.latestFirst" :key="n.id" :notification="n" />
    </ul>
    <StatusNote v-else-if="!store.loadError" kind="empty" class="note"
      >아직 알림이 없습니다.</StatusNote
    >
  </section>
</template>

<style scoped>
.panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  height: 100%;
}
.head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: var(--space-3);
  border-bottom: 1px solid var(--color-divider);
}
h2 {
  margin: 0;
  font-size: var(--text-lg);
}
.status {
  font-size: var(--text-xs);
  color: var(--color-text-muted);
}
.status::before {
  content: '';
  display: inline-block;
  width: 0.5rem;
  height: 0.5rem;
  margin-right: var(--space-1-5);
  border-radius: 50%;
  background: var(--color-border-strong);
}
.status.open::before {
  background: var(--color-success);
}
.status.connecting::before,
.status.reconnecting::before {
  background: var(--color-warning);
}
.list {
  flex: 1;
  margin: 0;
  padding: 0;
  list-style: none;
  overflow-y: auto;
}
.note {
  margin: var(--space-3);
}
</style>
