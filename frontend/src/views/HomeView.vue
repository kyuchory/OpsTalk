<script setup lang="ts">
import { onMounted, ref } from 'vue'
import OperatorMenu from '@/components/auth/OperatorMenu.vue'

// 뼈대 확인용 화면: Gateway 가 살아 있는지 표시합니다. 실제 화면은 fe/* 브랜치에서 만듭니다.
const gateway = ref<'확인 중' | 'UP' | 'DOWN'>('확인 중')

onMounted(async () => {
  try {
    const res = await fetch('/api/health')
    gateway.value = res.ok ? 'UP' : 'DOWN'
  } catch {
    gateway.value = 'DOWN'
  }
})
</script>

<template>
  <main style="font-family: sans-serif; padding: 2rem">
    <header style="display: flex; justify-content: space-between; align-items: center">
      <h1>OpsTalk</h1>
      <OperatorMenu />
    </header>
    <p>서버를 몰라도 말로 하는 재고·주문 운영</p>
    <p>프론트엔드 뼈대가 실행 중입니다.</p>
    <p>
      Gateway 상태: <strong>{{ gateway }}</strong>
    </p>
  </main>
</template>
