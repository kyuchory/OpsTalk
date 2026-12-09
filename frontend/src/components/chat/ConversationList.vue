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
  gap: 0.5rem;
  padding: 0.75rem;
  overflow-y: auto;
}
.new {
  padding: 0.5rem;
  border: 1px solid #c4cad1;
  border-radius: 6px;
  background: #fff;
  font-size: 0.875rem;
  cursor: pointer;
}
ul {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 0.125rem;
}
.item {
  width: 100%;
  padding: 0.5rem 0.625rem;
  border: none;
  border-radius: 6px;
  background: transparent;
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 0.125rem;
}
.item:hover {
  background: #eceff3;
}
.item.active {
  background: #e3ebfb;
}
.title {
  font-size: 0.875rem;
  color: #212529;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.time {
  font-size: 0.75rem;
  color: #868e96;
}
.empty {
  margin: 0.5rem 0;
  font-size: 0.8125rem;
  color: #868e96;
  text-align: center;
}
</style>
