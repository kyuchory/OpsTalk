<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import OperatorMenu from '@/components/auth/OperatorMenu.vue'
import ChatInput from '@/components/chat/ChatInput.vue'
import ConversationList from '@/components/chat/ConversationList.vue'
import MessageList from '@/components/chat/MessageList.vue'
import { useChatStore } from '@/stores/chat'

// 운영 채팅 (10 문서 1장). / = 새 대화, /conversations/:conversationId = 기존 대화 (새로고침해도 복원)
// 오른쪽 실시간 알림 칸과 3단 레이아웃은 사람 1의 fe/08·fe/18 에서 붙임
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
    <header class="top">
      <h1>OpsTalk</h1>
      <OperatorMenu />
    </header>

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
    </div>
  </div>
</template>

<style scoped>
.page {
  height: 100vh;
  display: flex;
  flex-direction: column;
  font-family: system-ui, sans-serif;
  color: #212529;
}
.top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0.625rem 1rem;
  border-bottom: 1px solid #dde1e6;
  background: #fff;
}
h1 {
  margin: 0;
  font-size: 1.125rem;
}
.body {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 15rem 1fr;
}
.side {
  border-right: 1px solid #dde1e6;
  background: #f8f9fa;
}
.chat {
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: #f5f6f8;
}
.banner {
  margin: 0;
  padding: 0.5rem 1rem;
  background: #fff5f5;
  color: #c92a2a;
  font-size: 0.875rem;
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
  font-size: 1.25rem;
}
.muted {
  margin: 0;
  color: #5f6b7a;
  font-size: 0.875rem;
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
  border: 1px solid #c4cad1;
  border-radius: 999px;
  background: #fff;
  font-size: 0.8125rem;
  cursor: pointer;
}
.examples button:hover {
  border-color: #3b6fd8;
  color: #3b6fd8;
}
</style>
