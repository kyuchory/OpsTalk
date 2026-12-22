<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ChatInput from '@/components/chat/ChatInput.vue'
import ConversationList from '@/components/chat/ConversationList.vue'
import MessageList from '@/components/chat/MessageList.vue'
import AppHeader from '@/components/layout/AppHeader.vue'
import NotificationPanel from '@/components/notification/NotificationPanel.vue'
import { useChatStore } from '@/stores/chat'

// 운영 채팅 (10 문서 1장). / = 새 대화, /conversations/:conversationId = 기존 대화 (새로고침해도 복원)
// 3단: 대화 목록 / 채팅 / 실시간 알림(fe/18). 상단 바는 AppHeader
const chat = useChatStore()
const route = useRoute()
const router = useRouter()
const input = ref<InstanceType<typeof ChatInput> | null>(null)

/** 처음 쓰는 사람을 위한 예시 질문 (조회 도구·정책 검색으로 답할 수 있는 것) */
const EXAMPLES = [
  'A-100 재고 몇 개야?',
  '재고 부족으로 보류된 주문 보여 줘',
  '가용 재고가 10개보다 적은 품목 알려 줘',
  '보류 주문은 어떤 순서로 재처리해?',
]

onMounted(() => {
  void chat.loadConversations()
})

// 주소 → 대화 열기
watch(
  () => route.params.conversationId,
  (param) => {
    const id = typeof param === 'string' ? param : null
    if (id === chat.currentId && (id !== null || chat.messages.length > 0)) {
      return // 첫 질문으로 대화가 생겨 주소만 바뀐 경우
    }
    if (id) {
      void chat.openConversation(id)
    } else {
      chat.newConversation()
    }
  },
  { immediate: true },
)

// 첫 질문으로 대화가 생기면 주소에 반영 (새로고침해도 이 대화로)
watch(
  () => chat.currentId,
  (id) => {
    if (id && route.params.conversationId !== id) {
      void router.replace({ name: 'conversation', params: { conversationId: id } })
    }
  },
)

function onOpen(conversationId: string) {
  void router.push({ name: 'conversation', params: { conversationId } })
}

function onCreate() {
  if (route.name === 'chat') {
    chat.newConversation()
  } else {
    void router.push({ name: 'chat' })
  }
}
</script>

<template>
  <div class="page">
    <AppHeader />

    <div class="body">
      <ConversationList
        class="side"
        :conversations="chat.conversations"
        :current-id="chat.currentId"
        @open="onOpen"
        @create="onCreate"
      />

      <main class="chat">
        <p v-if="chat.error" class="banner" role="alert">{{ chat.error }}</p>

        <p v-if="chat.loading" class="center muted">대화를 불러오는 중…</p>
        <section v-else-if="chat.messages.length === 0" class="center intro">
          <h2>무엇을 도와드릴까요?</h2>
          <p class="muted">재고·주문 현황을 묻거나, 처리 기준을 물어보세요.</p>
          <div class="examples">
            <button v-for="q in EXAMPLES" :key="q" type="button" @click="input?.fill(q)">
              {{ q }}
            </button>
          </div>
        </section>
        <MessageList v-else :messages="chat.messages" @retry="chat.retry" />

        <ChatInput ref="input" :disabled="chat.streaming || chat.loading" @send="chat.send" />
      </main>

      <aside class="notifications">
        <NotificationPanel />
      </aside>
    </div>
  </div>
</template>

<style scoped>
.page {
  height: 100vh;
  display: flex;
  flex-direction: column;
  font-family: var(--font-sans);
  color: var(--color-text);
}
.body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 15rem 1fr 20rem;
}
.side {
  border-right: 1px solid var(--color-border);
  background: var(--color-surface-subtle);
}
.chat {
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--color-bg);
}
.notifications {
  min-height: 0;
  border-left: 1px solid var(--color-border);
  background: var(--color-surface);
}
.banner {
  margin: 0;
  padding: 0.5rem 1rem;
  background: var(--color-danger-surface);
  color: var(--color-danger-text);
  font-size: var(--text-md);
}
.center {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 0.5rem;
  padding: 1rem;
  text-align: center;
}
.intro h2 {
  margin: 0;
  font-size: var(--text-xl);
}
.muted {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--text-md);
}
.examples {
  margin-top: 0.75rem;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 0.5rem;
  max-width: 36rem;
}
.examples button {
  padding: 0.5rem 0.75rem;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-full);
  background: var(--color-surface);
  font-size: var(--text-sm);
  cursor: pointer;
}
.examples button:hover {
  border-color: var(--color-primary);
  color: var(--color-primary);
}
</style>
