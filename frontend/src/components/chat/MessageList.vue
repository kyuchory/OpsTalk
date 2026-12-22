<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import type { UiMessage } from '@/stores/chat'
import MessageBubble from './MessageBubble.vue'

const props = defineProps<{ messages: UiMessage[] }>()
const emit = defineEmits<{ retry: [message: UiMessage] }>()

const scroller = ref<HTMLElement | null>(null)
/** 사용자가 위로 올려 읽는 중이면 따라 내려가지 않음 */
let stickToBottom = true

function onScroll() {
  const el = scroller.value
  if (el) {
    stickToBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 80
  }
}

// 새 메시지·토큰이 오면 아래로. 질문을 보내거나 대화를 새로 열면(개수가 바뀜) 항상 맨 아래로
watch(
  () => {
    const last = props.messages[props.messages.length - 1]
    return [props.messages.length, last?.text.length, last?.tools.length, last?.action] as const
  },
  async ([length], [previousLength]) => {
    if (length !== previousLength) {
      stickToBottom = true
    }
    if (!stickToBottom) {
      return
    }
    await nextTick()
    scroller.value?.scrollTo({ top: scroller.value.scrollHeight })
  },
)
</script>

<template>
  <div ref="scroller" class="messages" @scroll="onScroll">
    <div class="inner">
      <MessageBubble
        v-for="message in messages"
        :key="message.key"
        :message="message"
        @retry="emit('retry', $event)"
      />
    </div>
  </div>
</template>

<style scoped>
.messages {
  flex: 1;
  overflow-y: auto;
}
.inner {
  max-width: 52rem;
  margin: 0 auto;
  padding: var(--space-6) var(--space-4);
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
</style>
