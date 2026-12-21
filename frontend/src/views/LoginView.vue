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
  background: #f5f6f8;
  font-family: system-ui, sans-serif;
}
.card {
  width: 320px;
  padding: 2rem;
  background: #fff;
  border: 1px solid #dde1e6;
  border-radius: 8px;
  display: flex;
  flex-direction: column;
  gap: 0.75rem;
}
h1 {
  margin: 0;
  font-size: 1.5rem;
}
.subtitle {
  margin: 0 0 0.5rem;
  color: #5f6b7a;
  font-size: 0.875rem;
}
label {
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  font-size: 0.875rem;
  color: #343a40;
}
input {
  padding: 0.5rem 0.625rem;
  border: 1px solid #c4cad1;
  border-radius: 4px;
  font-size: 1rem;
}
input:focus {
  outline: 2px solid #3b6fd8;
  outline-offset: -1px;
}
button {
  margin-top: 0.5rem;
  padding: 0.625rem;
  border: none;
  border-radius: 4px;
  background: #3b6fd8;
  color: #fff;
  font-size: 1rem;
  cursor: pointer;
}
button:disabled {
  background: #9db3e3;
  cursor: default;
}
.error {
  margin: 0;
  color: #c92a2a;
  font-size: 0.875rem;
}
.notice {
  margin: 0;
  padding: 0.5rem;
  background: #fff8db;
  border-radius: 4px;
  font-size: 0.875rem;
}
</style>
