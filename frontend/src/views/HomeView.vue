<script setup lang="ts">
import OperatorMenu from '@/components/auth/OperatorMenu.vue'
import NotificationPanel from '@/components/notification/NotificationPanel.vue'

// 메인 화면 3단 배치 (docs/10 1장). 대화 목록·채팅은 fe/25 에서 채움
</script>

<template>
  <div class="home">
    <header class="top">
      <h1>OpsTalk</h1>
      <OperatorMenu />
    </header>
    <aside class="conversations">
      <p class="placeholder">대화 목록 (fe/25)</p>
    </aside>
    <main class="chat">
      <p class="placeholder">채팅 (fe/25)</p>
    </main>
    <aside class="notifications">
      <NotificationPanel />
    </aside>
  </div>
</template>

<style scoped>
.home {
  display: grid;
  grid-template-columns: 240px 1fr 320px;
  grid-template-rows: auto 1fr;
  grid-template-areas:
    'top top top'
    'conversations chat notifications';
  height: 100vh;
  font-family: sans-serif;
}
.top {
  grid-area: top;
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0 1rem;
  border-bottom: 1px solid #dfe3e7;
}
.top h1 {
  margin: 0.5rem 0;
  font-size: 1.25rem;
}
.conversations {
  grid-area: conversations;
  border-right: 1px solid #dfe3e7;
}
.chat {
  grid-area: chat;
}
.notifications {
  grid-area: notifications;
  min-height: 0;
  border-left: 1px solid #dfe3e7;
}
.placeholder {
  padding: 1rem;
  color: #8a939c;
  font-size: 0.875rem;
}
</style>
