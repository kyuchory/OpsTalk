<script setup lang="ts">
import type { Conversation } from '@/api/types'

defineProps<{ conversations: Conversation[]; currentId: string | null }>()
const emit = defineEmits<{ open: [conversationId: string]; create: [] }>()

const KST = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  month: 'numeric',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

/** 서버 시간은 UTC → 화면은 KST (types.ts 머리말) */
const formatTime = (iso: string) => KST.format(new Date(iso))
</script>

<template>
  <nav class="list" aria-label="대화 목록">
    <button type="button" class="new" @click="emit('create')">+ 새 대화</button>
    <ul>
      <li v-for="c in conversations" :key="c.conversationId">
        <button
          type="button"
          class="item"
          :class="{ active: c.conversationId === currentId }"
          :aria-current="c.conversationId === currentId ? 'page' : undefined"
          @click="emit('open', c.conversationId)"
        >
          <span class="title">{{ c.title ?? '새 대화' }}</span>
          <span class="time">{{ formatTime(c.updatedAt) }}</span>
        </button>
      </li>
    </ul>
    <p v-if="conversations.length === 0" class="empty">아직 대화가 없습니다.</p>
  </nav>
</template>

<style scoped>
.list {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-3);
  overflow-y: auto;
}
.new {
  padding: var(--space-2);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  font-size: var(--text-md);
  cursor: pointer;
}
ul {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-0-5);
}
.item {
  width: 100%;
  padding: var(--space-2) var(--space-2-5);
  border: none;
  border-radius: var(--radius-md);
  background: transparent;
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: var(--space-0-5);
}
.item:hover {
  background: var(--color-surface-hover);
}
.item.active {
  background: var(--color-primary-soft);
}
.title {
  font-size: var(--text-md);
  color: var(--color-text);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.time {
  font-size: var(--text-xs);
  color: var(--color-text-muted);
}
.empty {
  margin: var(--space-2) 0;
  font-size: var(--text-sm);
  color: var(--color-text-muted);
  text-align: center;
}
</style>
