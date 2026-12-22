<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useActionsStore } from '@/stores/actions'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'

// 로그인한 운영자 이름 + 로그아웃. 레이아웃(fe/08)의 상단 바에 놓는 용도
const auth = useAuthStore()
const chat = useChatStore()
const actions = useActionsStore()
const router = useRouter()
const leaving = ref(false)

async function logout() {
  leaving.value = true
  try {
    await auth.logout()
  } catch {
    // 서버 호출이 실패해도 화면 상태는 비웠으므로 로그인 화면으로
  } finally {
    leaving.value = false
    chat.reset() // 다음 운영자에게 이전 대화가 보이지 않게
    actions.reset()
    await router.replace({ name: 'login' })
  }
}
</script>

<template>
  <div v-if="auth.operator" class="operator">
    <span>{{ auth.operator.name }}</span>
    <button type="button" :disabled="leaving" @click="logout">로그아웃</button>
  </div>
</template>

<style scoped>
.operator {
  display: flex;
  flex-shrink: 0;
  white-space: nowrap;
  align-items: center;
  gap: var(--space-3);
  font-size: var(--text-md);
}
button {
  padding: var(--space-1) var(--space-3);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  cursor: pointer;
}
</style>
