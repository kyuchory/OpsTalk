<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ChatInput from '@/components/chat/ChatInput.vue'
import ConversationList from '@/components/chat/ConversationList.vue'
import MessageList from '@/components/chat/MessageList.vue'
import AppHeader from '@/components/layout/AppHeader.vue'
import NotificationPanel from '@/components/notification/NotificationPanel.vue'
import { useChatStore } from '@/stores/chat'
import StatusNote from '@/components/common/StatusNote.vue'

// 운영 채팅 (10 문서 1장). / = 새 대화, /conversations/:conversationId = 기존 대화 (새로고침해도 복원)
// 3단: 대화 목록 / 채팅 / 실시간 알림(fe/18). 상단 바는 AppHeader
const chat = useChatStore()
const route = useRoute()
const router = useRouter()
const input = ref<InstanceType<typeof ChatInput> | null>(null)

/** 처음 쓰는 사람을 위한 예시 질문 (조회 도구·정책 검색으로 답할 수 있는 것) */
/** 빈 화면 예시 질문. 누르면 입력칸에 채워짐 (바로 보내지 않음) */
const EXAMPLES = [
  { kind: '재고 조회', question: 'A-100 재고 몇 개야?' },
  { kind: '보류 주문', question: '재고 부족으로 보류된 주문 보여 줘' },
  { kind: '부족 품목', question: '가용 재고가 10개보다 적은 품목 알려 줘' },
  { kind: '처리 기준', question: '보류 주문은 어떤 순서로 재처리해?' },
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

      <main id="main" tabindex="-1" class="chat">
        <StatusNote v-if="chat.error" kind="error" class="banner">{{ chat.error }}</StatusNote>

        <div v-if="chat.loading" class="center">
          <StatusNote kind="loading">대화를 불러오는 중…</StatusNote>
        </div>
        <section v-else-if="chat.messages.length === 0" class="center intro">
          <h2>무엇을 도와드릴까요?</h2>
          <p class="muted">재고·주문 현황을 묻거나, 처리 기준을 물어보세요.</p>
          <ul class="examples">
            <li v-for="e in EXAMPLES" :key="e.question">
              <button type="button" @click="input?.fill(e.question)">
                <span class="kind">{{ e.kind }}</span>
                <span class="question">{{ e.question }}</span>
              </button>
            </li>
          </ul>
          <p class="hint">
            출고·재처리 같은 작업은 확인 카드로 먼저 보여 주고, <strong>예</strong>를 눌러야
            실행합니다.
          </p>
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
  height: 100dvh;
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
  margin: var(--space-3) var(--space-4) 0;
}
.center {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-2);
  padding: var(--space-4);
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
  width: 100%;
  max-width: 36rem;
  margin: var(--space-4) 0 0;
  padding: 0;
  list-style: none;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-2);
}
.examples button {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-1);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text);
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--duration-fast),
    background var(--duration-fast);
}
.examples button:hover {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}
.kind {
  font-size: var(--text-xs);
  font-weight: 600;
  color: var(--color-primary-strong);
}
.question {
  font-size: var(--text-md);
}
.hint {
  margin: var(--space-3) 0 0;
  font-size: var(--text-sm);
  color: var(--color-text-muted);
}

/* 좁은 화면: 대화 목록을 줄이고 알림은 아래로 */
@media (max-width: 1280px) {
  .body {
    grid-template-columns: 13rem 1fr 17rem;
  }
}
@media (max-width: 1024px) {
  .body {
    grid-template-columns: 12rem 1fr;
    grid-template-rows: minmax(0, 1fr) 12rem;
  }
  .side {
    grid-row: 1 / span 2;
  }
  .notifications {
    border-left: none;
    border-top: 1px solid var(--color-border);
  }
}
@media (max-width: 768px) {
  .examples {
    grid-template-columns: 1fr;
  }
}
</style>
