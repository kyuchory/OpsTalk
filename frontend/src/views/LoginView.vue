<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { safeRedirect } from '@/router'
import type { ApiError } from '@/api/types'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const username = ref('')
const password = ref('')
const submitting = ref(false)
const error = ref<string | null>(null)

const canSubmit = computed(
  () => username.value.trim() !== '' && password.value !== '' && !submitting.value,
)

/** 세션 만료로 넘어왔으면 안내 (redirect 가 있고 '/' 가 아님) */
const expired = computed(() => {
  const redirect = route.query.redirect
  return typeof redirect === 'string' && redirect !== '/'
})

function messageOf(e: ApiError): string {
  switch (e.code) {
    case 'LOGIN_FAILED':
      return '아이디 또는 비밀번호가 맞지 않습니다.'
    case 'VALIDATION_FAILED':
      return '아이디와 비밀번호를 입력해 주세요.'
    case 'NETWORK_ERROR':
    case 'INTERNAL_ERROR':
      return '서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.'
    default:
      return e.message
  }
}

async function submit() {
  if (!canSubmit.value) {
    return
  }
  submitting.value = true
  error.value = null
  try {
    await auth.login({ username: username.value.trim(), password: password.value })
    await router.replace(safeRedirect(route.query.redirect))
  } catch (e) {
    error.value = messageOf(e as ApiError)
    password.value = ''
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <main class="login">
    <form class="card" @submit.prevent="submit">
      <h1>OpsTalk</h1>
      <p class="subtitle">말로 하는 재고·주문 운영</p>

      <p v-if="expired && !error" class="notice">로그인이 필요합니다. 다시 로그인해 주세요.</p>

      <label>
        아이디
        <input
          v-model="username"
          name="username"
          autocomplete="username"
          autofocus
          :disabled="submitting"
        />
      </label>
      <label>
        비밀번호
        <input
          v-model="password"
          name="password"
          type="password"
          autocomplete="current-password"
          :disabled="submitting"
        />
      </label>

      <p v-if="error" class="error" role="alert">{{ error }}</p>

      <button type="submit" :disabled="!canSubmit">
        {{ submitting ? '로그인 중…' : '로그인' }}
      </button>
    </form>
  </main>
</template>

<style scoped>
.login {
  min-height: 100vh;
  display: grid;
  place-items: center;
  background: var(--color-bg);
  font-family: var(--font-sans);
}
.card {
  width: 320px;
  padding: var(--space-8);
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
h1 {
  margin: 0;
  font-size: var(--text-2xl);
}
.subtitle {
  margin: 0 0 var(--space-2);
  color: var(--color-text-muted);
  font-size: var(--text-md);
}
label {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  font-size: var(--text-md);
  color: var(--color-text);
}
input {
  padding: var(--space-2) var(--space-2-5);
  border: 1px solid var(--color-border-input);
  border-radius: var(--radius-sm);
  font-size: var(--text-lg);
}
input:focus {
  outline: 2px solid var(--color-focus);
  outline-offset: -1px;
}
button {
  margin-top: var(--space-2);
  padding: var(--space-2-5);
  border: none;
  border-radius: var(--radius-sm);
  background: var(--color-primary);
  color: var(--color-on-primary);
  font-size: var(--text-lg);
  cursor: pointer;
}
button:disabled {
  background: var(--color-primary-disabled);
  cursor: default;
}
.error {
  margin: 0;
  color: var(--color-danger-text);
  font-size: var(--text-md);
}
.notice {
  margin: 0;
  padding: var(--space-2);
  background: var(--color-warning-soft);
  border-radius: var(--radius-sm);
  font-size: var(--text-md);
}
</style>
