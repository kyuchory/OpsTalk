<script setup lang="ts">
import { computed } from 'vue'
import ActionCard from '@/components/action/ActionCard.vue'
import { useChatStore, type UiMessage } from '@/stores/chat'
import ToolProgress from './ToolProgress.vue'

const props = defineProps<{ message: UiMessage }>()
const emit = defineEmits<{ retry: [message: UiMessage] }>()

const chat = useChatStore()

const isUser = computed(() => props.message.role === 'USER')
/** 첫 글자가 오기 전 (도구도 안 부름) → 생각 중 표시 */
const waiting = computed(
  () =>
    props.message.status === 'streaming' &&
    props.message.text === '' &&
    props.message.tools.length === 0,
)
</script>

<template>
  <div class="row" :class="{ user: isUser }">
    <div class="bubble" :class="{ user: isUser, failed: message.status === 'failed' }">
      <p v-if="message.text" class="text">{{ message.text }}</p>
      <p v-else-if="waiting" class="thinking" aria-label="답변 준비 중">
        <span></span><span></span><span></span>
      </p>

      <ToolProgress v-if="message.tools.length" :tools="message.tools" />

      <!-- 확인 카드 (사람 1, 10 문서 8장 컴포넌트 경계) -->
      <ActionCard
        v-if="message.action"
        :card="message.action"
        @follow-up="(text, card) => chat.appendAssistant(text, card)"
      />

      <p v-if="message.error" class="error" role="alert">{{ message.error }}</p>
    </div>
    <button v-if="message.retry" type="button" class="retry" @click="emit('retry', message)">
      다시 보내기
    </button>
  </div>
</template>

<style scoped>
.row {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-1);
}
.row.user {
  align-items: flex-end;
}
.bubble {
  max-width: min(42rem, 85%);
  padding: var(--space-2-5) var(--space-3-5);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}
.bubble.user {
  background: var(--color-primary);
  border-color: var(--color-primary);
  color: var(--color-on-primary);
}
.bubble.failed {
  border-color: var(--color-danger-border);
}
.text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.55;
}
.thinking {
  margin: 0;
  display: flex;
  gap: var(--space-1);
  padding: var(--space-1) 0;
}
.thinking span {
  width: 0.375rem;
  height: 0.375rem;
  border-radius: 50%;
  background: var(--color-border-input);
  animation: blink 1.2s infinite ease-in-out;
}
.thinking span:nth-child(2) {
  animation-delay: 0.2s;
}
.thinking span:nth-child(3) {
  animation-delay: 0.4s;
}
@keyframes blink {
  0%,
  80%,
  100% {
    opacity: 0.3;
  }
  40% {
    opacity: 1;
  }
}
.error {
  margin: 0;
  color: var(--color-danger-text);
  font-size: var(--text-md);
}
.retry {
  padding: var(--space-0-5) var(--space-2-5);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font-size: var(--text-sm);
  cursor: pointer;
}
</style>
